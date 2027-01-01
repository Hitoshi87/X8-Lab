/* In-memory backing for the disconnected guest's network accounting.
 * IDs are opaque array indexes, not actual file descriptors. No kernel
 * program, socket, file or network interface is opened here. */
#include <jni.h>
#include <string.h>
#include <pthread.h>

/* This profile has no packet processing programs and no Ethernet device. */
JNIEXPORT jboolean JNICALL
Java_android_net_connectivity_com_android_net_module_util_TcUtils_isBpfProgramUsable(
        JNIEnv *env, jclass cls, jstring program) {
    return JNI_FALSE;
}
JNIEXPORT jboolean JNICALL
Java_android_net_connectivity_com_android_net_module_util_TcUtils_isEthernet(
        JNIEnv *env, jclass cls, jstring device) {
    return JNI_FALSE;
}
JNIEXPORT jint JNICALL
Java_android_net_connectivity_com_android_net_module_util_BpfUtils_native_1getProgramIdFromCgroup(
        JNIEnv *env, jclass cls, jint type, jstring group) {
    return 0;
}

#define COUNT 64
#define ROWS 1024
#define FIRST_ID 0x40000000
static char names[COUNT][256];
struct row {
    int id, keylen, valuelen;
    unsigned char key[128], value[512];
};
static struct row table[ROWS];
static pthread_mutex_t mutex = PTHREAD_MUTEX_INITIALIZER;

static void error(JNIEnv *e, const char *msg) {
    jclass type=(*e)->FindClass(e,"java/lang/IllegalStateException");
    if (type) (*e)->ThrowNew(e,type,msg);
}

static jint open_map(JNIEnv *e,jclass cls,jstring name,jint a,jint b,jint c) {
    if (!name) return -1;
    const char *text=(*e)->GetStringUTFChars(e,name,NULL);
    if (!text) return -1;
    int id=-1;
    if (strlen(text)<sizeof(names[0]) && *text) {
        pthread_mutex_lock(&mutex);
        for (int i=0;i<COUNT;i++) {
            if (names[i][0] && strcmp(names[i],text)!=0) continue;
            strcpy(names[i],text);
            id=FIRST_ID+i;
            break;
        }
        pthread_mutex_unlock(&mutex);
    }
    (*e)->ReleaseStringUTFChars(e,name,text);
    if (id<0) error(e,"Offline table limit reached");
    return id;
}

static int get_bytes(JNIEnv *e,jbyteArray array,unsigned char *bytes,int limit) {
    if (!array) return 0;
    int n=(*e)->GetArrayLength(e,array);
    if (n<=0 || n>limit) { error(e,"Invalid offline record size"); return -1; }
    (*e)->GetByteArrayRegion(e,array,0,n,(jbyte *)bytes);
    return (*e)->ExceptionCheck(e) ? -1 : n;
}

enum action { FIND, NEXT, DELETE_ROW, PUT };
static jboolean record(JNIEnv *e,enum action op,jint id,jbyteArray key,jbyteArray value,jint mode) {
    if (id<FIRST_ID || id>=FIRST_ID+COUNT) return JNI_FALSE;
    struct row local={.id=id};
    local.keylen=get_bytes(e,key,local.key,sizeof(local.key));
    if (local.keylen<0 || (!local.keylen && op!=NEXT)) return JNI_FALSE;
    if (op==PUT) {
        local.valuelen=get_bytes(e,value,local.value,sizeof(local.value));
        if (local.valuelen<=0) return JNI_FALSE;
    }
    int found=-1, free_index=-1;
    const char *problem=NULL;
    pthread_mutex_lock(&mutex);
    for (int i=0;i<ROWS;i++) {
        if (!table[i].id && free_index<0) free_index=i;
        if (table[i].id==id && table[i].keylen==local.keylen &&
                !memcmp(table[i].key,local.key,local.keylen)) { found=i; break; }
    }
    if (op==NEXT) {
        int first=found+1;
        found=-1;
        for (int i=first;i<ROWS;i++) if (table[i].id==id) { found=i; break; }
    }
    if (op==PUT) {
        if (mode==1 && found>=0) problem="Duplicate record";
        else if (mode==2 && found<0) problem="Missing record";
        else {
            if (found<0) found=free_index;
            if (found<0) problem="Too many offline records";
            else table[found]=local;
        }
    } else if (found>=0) {
        if (op==DELETE_ROW) table[found].id=0;
        else local=table[found];
    }
    pthread_mutex_unlock(&mutex);
    if (problem) { error(e,problem); return JNI_FALSE; }
    if (found<0) return JNI_FALSE;
    if (op==FIND || op==NEXT) {
        int n=op==FIND ? local.valuelen : local.keylen;
        if (!value || (*e)->GetArrayLength(e,value)!=n) {
            error(e,"Offline record layout mismatch");
            return JNI_FALSE;
        }
        (*e)->SetByteArrayRegion(e,value,0,n,(jbyte *)(op==FIND ? local.value:local.key));
    }
    return JNI_TRUE;
}
static void save(JNIEnv *e,jclass c,jint id,jbyteArray k,jbyteArray v,jint m) {
    record(e,PUT,id,k,v,m);
}
static jboolean find(JNIEnv *e,jclass c,jint id,jbyteArray k,jbyteArray v) {
    return record(e,FIND,id,k,v,0);
}
static jboolean next(JNIEnv *e,jclass c,jint id,jbyteArray k,jbyteArray v) {
    return record(e,NEXT,id,k,v,0);
}
static jboolean drop(JNIEnv *e,jclass c,jint id,jbyteArray k) {
    return record(e,DELETE_ROW,id,k,NULL,0);
}
static void sync_rows(JNIEnv *e,jclass c) {
    pthread_mutex_lock(&mutex);
    pthread_mutex_unlock(&mutex);
}
static JNINativeMethod methods[]={
    {"nativeBpfFdGet","(Ljava/lang/String;III)I",(void *)open_map},
    {"nativeWriteToMapEntry","(I[B[BI)V",(void *)save},
    {"nativeFindMapEntry","(I[B[B)Z",(void *)find},
    {"nativeGetNextMapKey","(I[B[B)Z",(void *)next},
    {"nativeDeleteMapEntry","(I[B)Z",(void *)drop},
    {"nativeSynchronizeKernelRCU","()V",(void *)sync_rows},
};
JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm,void *reserved) {
    JNIEnv *e=NULL;
    if ((*vm)->GetEnv(vm,(void **)&e,JNI_VERSION_1_6)!=JNI_OK) return JNI_ERR;
    jclass cls=(*e)->FindClass(e,"android/net/connectivity/com/android/net/module/util/BpfMap");
    if (!cls || (*e)->RegisterNatives(e,cls,methods,sizeof(methods)/sizeof(methods[0]))) return JNI_ERR;
    return JNI_VERSION_1_6;
}

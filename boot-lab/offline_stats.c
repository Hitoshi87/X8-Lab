/* Guest-only offline profile. No interfaces, traffic or network tracing.
 * CLAT, packet and test-network APIs are deliberately unavailable. */
#include <jni.h>
#include <android/log.h>

#define PREFIX "android/net/connectivity/com/android/server/"
#define ENTRY "Landroid/net/NetworkStats$Entry;"

static jobject service(JNIEnv *env, jclass cls, jstring name) {
    jclass mgr = (*env)->FindClass(env, "android/os/ServiceManager");
    if (!mgr) return NULL;
    jmethodID lookup = (*env)->GetStaticMethodID(env,mgr,"waitForService",
            "(Ljava/lang/String;)Landroid/os/IBinder;");
    return lookup ? (*env)->CallStaticObjectMethod(env,mgr,lookup,name) : NULL;
}
static jint read_empty(JNIEnv *env, jclass cls, jobject stats) { return 0; }
static jobject zero(JNIEnv *env, jclass cls) {
    jclass entry = (*env)->FindClass(env,"android/net/NetworkStats$Entry");
    if (!entry) return NULL;
    jmethodID ctor = (*env)->GetMethodID(env,entry,"<init>","()V");
    return ctor ? (*env)->NewObject(env,entry,ctor) : NULL;
}
static jobject iface(JNIEnv *env,jclass cls,jstring name) { return zero(env,cls); }
static jobject uid(JNIEnv *env,jclass cls,jint id) { return zero(env,cls); }
static void no_trace(JNIEnv *env,jclass cls) {}
static JNINativeMethod wrapper[] = {
    {"nativeWaitForService","(Ljava/lang/String;)Landroid/os/IBinder;",(void *)service}
};
static JNINativeMethod factory[] = {
    {"nativeReadNetworkStatsDetail","(Landroid/net/NetworkStats;)I",(void *)read_empty},
    {"nativeReadNetworkStatsDev","(Landroid/net/NetworkStats;)I",(void *)read_empty}
};
static JNINativeMethod counters[] = {
    {"nativeGetIfaceStat","(Ljava/lang/String;)" ENTRY,(void *)iface},
    {"nativeGetTotalStat","()" ENTRY,(void *)zero},
    {"nativeGetUidStat","(I)" ENTRY,(void *)uid},
    {"nativeInitNetworkTracing","()V",(void *)no_trace}
};
static int bind_methods(JNIEnv *env,const char *name,JNINativeMethod *methods,int count) {
    jclass cls=(*env)->FindClass(env,name);
    return cls && (*env)->RegisterNatives(env,cls,methods,count)==0;
}
JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm,void *reserved) {
    JNIEnv *env=NULL;
    if ((*vm)->GetEnv(vm,(void **)&env,JNI_VERSION_1_6)!=JNI_OK ||
        !bind_methods(env,PREFIX "ServiceManagerWrapper",wrapper,1) ||
        !bind_methods(env,PREFIX "net/NetworkStatsFactory",factory,2) ||
        !bind_methods(env,PREFIX "net/NetworkStatsService",counters,4)) return JNI_ERR;
    __android_log_write(ANDROID_LOG_INFO,"X8Offline","Guest counters initialized without host network access");
    return JNI_VERSION_1_6;
}

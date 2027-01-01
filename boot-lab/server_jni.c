/* Disposable PKB110 guest only. The eager Zygote loads the OPPO JNI
 * implementations. The server announces its process role to the private
 * broker, then calls the unchanged server library from the pinned ROM. */
#include <android/log.h>
#include <dlfcn.h>
#include <jni.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

typedef jint (*load_fn)(JavaVM *, void *);

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    // Claim this trial's single guest server role before any guest apps run.
    struct sockaddr_un endpoint = {.sun_family=AF_UNIX,.sun_path="/dev/binderfs/x8-policy"};
    int fd=socket(AF_UNIX,SOCK_SEQPACKET|SOCK_CLOEXEC,0);
    char ack[2];
    int registered=getuid()==1000 && fd>=0 &&
            !connect(fd,(struct sockaddr *)&endpoint,sizeof endpoint) &&
            send(fd,"system_server",13,MSG_NOSIGNAL)==13 &&
            recv(fd,ack,2,0)==2 && ack[0]=='O' && ack[1]=='K';
    if (fd>=0) close(fd);
    __android_log_print(registered ? ANDROID_LOG_INFO : ANDROID_LOG_ERROR,
            "X8JNI","Guest system_server role %s",registered ? "registered":"unavailable");
    const char *lib="/system/lib64/x8-real/libandroid_servers.so";
    void *handle=dlopen(lib,RTLD_NOW|RTLD_LOCAL);
    load_fn load=handle ? (load_fn)dlsym(handle,"JNI_OnLoad") : NULL;
    if (!load) {
        __android_log_print(ANDROID_LOG_ERROR,"X8JNI","%s: %s",lib,dlerror());
        return JNI_ERR;
    }
    return load(vm,reserved);
}

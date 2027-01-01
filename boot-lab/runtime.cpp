#include <jni.h>
#include <string>
#include <vector>

extern "C" int x8_broker(int, char**);
int x8_display(int, char**);

extern "C" JNIEXPORT jint JNICALL
Java_org_x8lab_boot_RuntimeService_run(JNIEnv* env, jclass, jboolean display, jobjectArray args) {
    if (!args) return 2;
    int argc=env->GetArrayLength(args);
    if (argc<2 || argc>16) return 2;
    std::vector<std::string> strings;
    for (int i=0;i<argc;++i) {
        auto s=static_cast<jstring>(env->GetObjectArrayElement(args,i));
        if (!s) return 2;
        const char* text=env->GetStringUTFChars(s,nullptr);
        if (!text) return 2;
        strings.emplace_back(text);
        env->ReleaseStringUTFChars(s,text);
        env->DeleteLocalRef(s);
    }
    std::vector<char*> argv;
    for (auto& s:strings) argv.push_back(s.data());
    argv.push_back(nullptr);
    return display ? x8_display(argc,argv.data()) : x8_broker(argc,argv.data());
}

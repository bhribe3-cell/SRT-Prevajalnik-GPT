// Use Unicode Windows paths all the way to the bundled VM. Do not rely on
// JAVA_HOME, PATH, the calling directory, or the user's ANSI code page.
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <jni.h>
#include <string>
#include <filesystem>

int WINAPI wWinMain(HINSTANCE,HINSTANCE,PWSTR argsText,int) {
    wchar_t self[32768];
    if(!GetModuleFileNameW(nullptr,self,32768)) return 1;
    auto root=std::filesystem::path(self).parent_path();
    auto bin=root/L"runtime"/L"bin";
    if(!SetCurrentDirectoryW((root/L"app").c_str())) return 2;
    SetEnvironmentVariableW(L"SRT_WIN_HOME",(root/L"app").c_str());
    SetDllDirectoryW(bin.c_str());
    HMODULE library=LoadLibraryExW((bin/L"server"/L"jvm.dll").c_str(),nullptr,0);
    if(!library)return 3;
    auto create=reinterpret_cast<decltype(&JNI_CreateJavaVM)>(GetProcAddress(library,"JNI_CreateJavaVM"));
    if(!create)return 4;
    char cp[]="-Djava.class.path=desktop.jar;flatlaf.jar;json.jar";
    char heap[]="-Xmx1024m";
    JavaVMOption options[]={{cp,nullptr},{heap,nullptr}};
    JavaVMInitArgs args={JNI_VERSION_1_8,2,options,JNI_FALSE};
    JavaVM* vm=nullptr;
    JNIEnv* env=nullptr;
    if(create(&vm,reinterpret_cast<void**>(&env),&args)!=JNI_OK)return 5;
    const bool test=wcscmp(argsText,L"--check")==0 && GetEnvironmentVariableW(L"SRT_TEST_ROOT",nullptr,0)>0;
    jclass studio=env->FindClass(test?"si/srtprevajalnik/gpt/WindowChecks":"si/srtprevajalnik/gpt/Studio");
    auto mainMethod=studio?env->GetStaticMethodID(studio,"main","([Ljava/lang/String;)V"):nullptr;
    if(mainMethod)env->CallStaticVoidMethod(studio,mainMethod,env->NewObjectArray(0,env->FindClass("java/lang/String"),nullptr));
    bool failed=env->ExceptionCheck()||!mainMethod;
    if(failed)env->ExceptionDescribe();
    vm->DestroyJavaVM();
    return failed?6:0;
}

// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

// Sykino.exe: starts Java inside itself (jvm.dll from the runtime beside it) and runs the app, so Windows
// shows Sykino with its own icon in the taskbar and Task Manager rather than "Java". No C library: the
// handful of Windows calls are declared here and linked against import libraries made from .def files
// (tools/package-windows.sh builds it on Linux with clang and lld-link).

#include <jni.h>

#define WINAPI __stdcall
#define IMPORT __declspec(dllimport)
typedef void *HANDLE;
typedef int BOOL;
typedef unsigned long DWORD;
typedef unsigned short wchar_t;   // UTF-16, as Windows has it

typedef struct {
    DWORD attributes;
    DWORD created[2], accessed[2], written[2];
    DWORD sizeHigh, sizeLow, reserved0, reserved1;
    wchar_t name[260];
    wchar_t shortName[14];
} FindData;   // WIN32_FIND_DATAW

IMPORT DWORD WINAPI GetModuleFileNameW(HANDLE module, wchar_t *path, DWORD size);
IMPORT BOOL WINAPI SetCurrentDirectoryW(const wchar_t *path);
IMPORT HANDLE WINAPI LoadLibraryExW(const wchar_t *path, HANDLE reserved, DWORD flags);
IMPORT BOOL WINAPI SetDllDirectoryW(const wchar_t *path);
IMPORT void *WINAPI GetProcAddress(HANDLE module, const char *name);
IMPORT HANDLE WINAPI FindFirstFileW(const wchar_t *pattern, FindData *found);
IMPORT BOOL WINAPI FindNextFileW(HANDLE find, FindData *found);
IMPORT BOOL WINAPI FindClose(HANDLE find);
IMPORT HANDLE WINAPI CreateThread(void *security, unsigned long long stack, DWORD (WINAPI *start)(void *), void *arg, DWORD flags, DWORD *id);
IMPORT DWORD WINAPI WaitForSingleObject(HANDLE handle, DWORD ms);
IMPORT BOOL WINAPI GetExitCodeThread(HANDLE thread, DWORD *code);
IMPORT void WINAPI ExitProcess(unsigned code);
IMPORT int WINAPI WideCharToMultiByte(unsigned page, DWORD flags, const wchar_t *text, int length, char *out, int size, const char *fallback, BOOL *used);
IMPORT int WINAPI MessageBoxW(HANDLE owner, const wchar_t *text, const wchar_t *title, unsigned type);

// the compiler may call these for copies and clears; there's no C library to bring them
void *memset(void *d, int c, unsigned long long n) { unsigned char *p = d; while (n--) *p++ = (unsigned char)c; return d; }
void *memcpy(void *d, const void *s, unsigned long long n) { unsigned char *p = d; const unsigned char *q = s; while (n--) *p++ = *q++; return d; }

typedef jint (JNICALL *CreateJavaVM)(JavaVM **vm, void **env, void *args);

static wchar_t dir[2048];
static wchar_t jvmPath[2400];
static wchar_t binPath[2400];
static char classPath[65536];
static char classPathOption[65600];

static void fail(const wchar_t *why) {
    MessageBoxW(0, why, L"Sykino", 0x10);   // MB_ICONERROR
    ExitProcess(1);
}

static int append(char *to, int at, int size, const char *s) {
    while (*s && at < size - 1) to[at++] = *s++;
    to[at] = 0;
    return at;
}

/** lib\a.jar;lib\b.jar;… (relative: the current folder is Sykino's own, so a name like Zoë in its path is no trouble). */
static void findJars(void) {
    FindData f;
    int at = 0;
    HANDLE find = FindFirstFileW(L"lib\\*.jar", &f);
    if (find == (HANDLE)(long long)-1) fail(L"Sykino couldn't start: some of its files are missing. Install Sykino again.");
    do {
        char name[1040];
        int n = WideCharToMultiByte(65001, 0, f.name, -1, name, sizeof name, 0, 0);   // CP_UTF8
        if (n <= 0) continue;
        if (at > 0) at = append(classPath, at, sizeof classPath, ";");
        at = append(classPath, at, sizeof classPath, "lib\\");
        at = append(classPath, at, sizeof classPath, name);
    } while (FindNextFileW(find, &f));
    FindClose(find);
}

static DWORD WINAPI run(void *unused) {
    (void)unused;
    DWORD n = GetModuleFileNameW(0, dir, sizeof dir / sizeof dir[0]);
    if (n == 0 || n >= sizeof dir / sizeof dir[0]) fail(L"Sykino couldn't find its own folder.");
    while (n > 0 && dir[n - 1] != L'\\') n--;
    dir[n] = 0;
    SetCurrentDirectoryW(dir);

    int i = 0;
    for (const wchar_t *p = dir; *p; p++) binPath[i++] = *p;
    for (const wchar_t *p = L"runtime\\bin"; *p; p++) binPath[i++] = *p;
    binPath[i] = 0;
    i = 0;
    for (const wchar_t *p = binPath; *p; p++) jvmPath[i++] = *p;
    for (const wchar_t *p = L"\\server\\jvm.dll"; *p; p++) jvmPath[i++] = *p;
    jvmPath[i] = 0;
    // jvm.dll needs the C runtime beside java.exe (runtime\bin), one folder up from itself
    SetDllDirectoryW(binPath);
    HANDLE jvm = LoadLibraryExW(jvmPath, 0, 0x00000008);   // LOAD_WITH_ALTERED_SEARCH_PATH
    if (!jvm) fail(L"Sykino couldn't start: its Java is missing. Install Sykino again.");
    CreateJavaVM create = (CreateJavaVM)GetProcAddress(jvm, "JNI_CreateJavaVM");
    if (!create) fail(L"Sykino couldn't start: its Java doesn't work. Install Sykino again.");

    findJars();
    append(classPathOption, append(classPathOption, 0, sizeof classPathOption, "-Djava.class.path="), sizeof classPathOption, classPath);
    JavaVMOption options[] = {
        { classPathOption, 0 },
        { "-Xss4m", 0 },
        // ZGC: Java's tidy-ups no longer stop the app for 5 to 25 ms (see desktop/build.gradle.kts)
        { "-XX:+UseZGC", 0 },
        { "-XX:+ZGenerational", 0 },
        { "-XX:ZUncommitDelay=30", 0 },
        // libmpv-2.dll sits beside Sykino.exe
        { "-Djna.library.path=.", 0 },
        { "-Dsun.java.command=app.sykino.desktop.MainKt", 0 },
        { "-Dsykino.launcher=windows", 0 },
    };
    JavaVMInitArgs args;
    args.version = JNI_VERSION_10;
    args.nOptions = sizeof options / sizeof options[0];
    args.options = options;
    args.ignoreUnrecognized = JNI_FALSE;
    JavaVM *vm;
    JNIEnv *env;
    if (create(&vm, (void **)&env, &args) != JNI_OK) fail(L"Sykino couldn't start Java. Restarting the computer usually sorts it out.");

    DWORD code = 0;
    jclass app = (*env)->FindClass(env, "app/sykino/desktop/MainKt");
    jmethodID main = app ? (*env)->GetStaticMethodID(env, app, "main", "([Ljava/lang/String;)V") : 0;
    jclass string = (*env)->FindClass(env, "java/lang/String");
    if (!main || !string) {
        (*env)->ExceptionDescribe(env);
        fail(L"Sykino couldn't start: some of its files are missing. Install Sykino again.");
    }
    (*env)->CallStaticVoidMethod(env, app, main, (*env)->NewObjectArray(env, 0, string, 0));
    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionDescribe(env); code = 1; }
    // waits for the app's own threads, as java.exe does
    (*vm)->DestroyJavaVM(vm);
    return code;
}

void start(void) {
    // the app runs on a thread with a roomy stack, as java.exe does (the first thread's is fixed when Windows starts it)
    HANDLE t = CreateThread(0, 8u << 20, run, 0, 0x00010000, 0);   // STACK_SIZE_PARAM_IS_A_RESERVATION
    if (!t) fail(L"Sykino couldn't start.");
    WaitForSingleObject(t, 0xFFFFFFFF);
    DWORD code = 1;
    GetExitCodeThread(t, &code);
    ExitProcess(code);
}

// SPDX-License-Identifier: GPL-3.0-or-later
// The folder picker callback lives once in the Android process, outside the
// engine objects whose symbols are localized for the combined app.
#include "../sdl/host_os.hpp"

#include <SDL3/SDL_system.h>
#include <jni.h>

#include <mutex>

namespace hostos {
namespace {
struct ImportPick {
    void (*done)(void *, const char *);
    void *user;
};
ImportPick pending_pick{};
std::mutex pending_pick_mutex;
}  // namespace

bool android_pick_import_folder(const std::string &staging, void (*done)(void *, const char *), void *user)
{
    JNIEnv *env = (JNIEnv *)SDL_GetAndroidJNIEnv();
    jobject activity = (jobject)SDL_GetAndroidActivity();
    if (!env || !activity) return false;
    jclass cls = env->GetObjectClass(activity);
    if (!cls) return false;
    jmethodID pick = env->GetStaticMethodID(cls, "pickFolder", "(Ljava/lang/String;)Z");
    if (!pick) {
        env->DeleteLocalRef(cls);
        return false;
    }
    jstring destination = env->NewStringUTF(staging.c_str());
    if (!destination) {
        env->DeleteLocalRef(cls);
        return false;
    }
    {
        std::lock_guard<std::mutex> lock(pending_pick_mutex);
        pending_pick = ImportPick{done, user};
    }
    bool started = env->CallStaticBooleanMethod(cls, pick, destination);
    env->DeleteLocalRef(destination);
    env->DeleteLocalRef(cls);
    if (!started) {
        std::lock_guard<std::mutex> lock(pending_pick_mutex);
        pending_pick = ImportPick{};
    }
    return started;
}

void android_complete_import_pick(const std::string &chosen)
{
    ImportPick pick;
    {
        std::lock_guard<std::mutex> lock(pending_pick_mutex);
        pick = pending_pick;
        pending_pick = ImportPick{};
    }
    if (pick.done) pick.done(pick.user, chosen.c_str());
}
}  // namespace hostos

// RA2Activity.nativeFolderChosen (the copy finished, on its own thread): runs the
// active engine's callback with the staging folder, or "" for cancel/failure.
extern "C" JNIEXPORT void JNICALL Java_io_github_ra2native_RA2_RA2Activity_nativeFolderChosen(
    JNIEnv *env, jclass, jstring path)
{
    std::string chosen;
    if (path) {
        const char *utf = env->GetStringUTFChars(path, nullptr);
        if (utf) {
            chosen = utf;
            env->ReleaseStringUTFChars(path, utf);
        }
    }
    hostos::android_complete_import_pick(chosen);
}

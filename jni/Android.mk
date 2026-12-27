# Builds libblood_jni.so for arm64-v8a only, linking the prebuilt libteclado_blood.so
# shipped in app/src/main/jniLibs/arm64-v8a. Reproduce from teclado_blood_app/ with
# NDK r28c (ANDROID_NDK_HOME points at the NDK install):
#   "$ANDROID_NDK_HOME/ndk-build" \
#     NDK_PROJECT_PATH=. APP_BUILD_SCRIPT=jni/Android.mk APP_ABI=arm64-v8a \
#     APP_PLATFORM=android-28 NDK_LIBS_OUT=<tmp>/arm64-libs-out \
#     NDK_OUT=<tmp>/ndk-obj-arm64
#   cp <tmp>/arm64-libs-out/arm64-v8a/libblood_jni.so app/src/main/jniLibs/arm64-v8a/
# Keep NDK_LIBS_OUT outside app/src/main/jniLibs: ndk-build r28c runs
# clean-installed-binaries, which deletes NDK_LIBS_OUT/<abi>/* before installing, so
# pointing it at jniLibs would delete the prebuilt libteclado_blood.so that
# LOCAL_SRC_FILES reads. Copy only libblood_jni.so back; the installed
# libteclado_blood.so copy is rewritten by ndk-build and must not replace the prebuilt.
LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_MODULE := teclado_blood
LOCAL_SRC_FILES := ../app/src/main/jniLibs/arm64-v8a/libteclado_blood.so
LOCAL_STRIP_MODULE := false
include $(PREBUILT_SHARED_LIBRARY)

include $(CLEAR_VARS)
LOCAL_MODULE := blood_jni
LOCAL_SRC_FILES := blood_jni.c
LOCAL_C_INCLUDES := $(LOCAL_PATH)
LOCAL_CFLAGS := -std=c11 -O2 -Wall -Wextra -Werror
LOCAL_LDFLAGS := -Wl,-z,max-page-size=16384
LOCAL_SHARED_LIBRARIES := teclado_blood
include $(BUILD_SHARED_LIBRARY)

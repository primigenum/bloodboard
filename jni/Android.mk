# Builds libblood_jni.so for arm64-v8a only, linking the prebuilt libteclado_blood.so
# shipped in app/src/main/jniLibs/arm64-v8a. Reproduce from teclado_blood_app/:
#   /opt/android-sdk/ndk/28.2.13676358/ndk-build \
#     NDK_PROJECT_PATH=. APP_BUILD_SCRIPT=jni/Android.mk APP_ABI=arm64-v8a \
#     APP_PLATFORM=android-28 NDK_LIBS_OUT=app/src/main/jniLibs \
#     NDK_OUT=/tmp/teclado_blood-obj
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

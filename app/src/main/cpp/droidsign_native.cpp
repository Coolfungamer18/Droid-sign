#include <jni.h>
#include <string>
#include <fstream>
#include <cstdint>
#include <vector>

namespace {
    constexpr uint32_t MH_MAGIC_64 = 0xfeedfacf;
    constexpr uint32_t MH_CIGAM_64 = 0xcffaedfe;
    constexpr uint32_t FAT_MAGIC = 0xcafebabe;
    constexpr uint32_t FAT_CIGAM = 0xbebafeca;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_droidsign_app_ipa_1signer_IpaSignerEngine_nativeInspectMachO(
        JNIEnv* env,
        jobject /* thiz */,
        jstring filePath) {
    const char* pathChars = env->GetStringUTFChars(filePath, nullptr);
    if (!pathChars) {
        return env->NewStringUTF("ERROR: Invalid path");
    }

    std::ifstream file(pathChars, std::ios::binary);
    env->ReleaseStringUTFChars(filePath, pathChars);

    if (!file.is_open()) {
        return env->NewStringUTF("ERROR: Unable to open binary");
    }

    uint32_t magic = 0;
    file.read(reinterpret_cast<char*>(&magic), sizeof(magic));
    if (file.gcount() != sizeof(magic)) {
        return env->NewStringUTF("ERROR: Truncated binary header");
    }

    std::string result;
    if (magic == MH_MAGIC_64 || magic == MH_CIGAM_64) {
        result = "Mach-O 64-bit";
    } else if (magic == FAT_MAGIC || magic == FAT_CIGAM) {
        result = "Universal (FAT) Mach-O";
    } else {
        result = "Unknown/Non-Mach-O header";
    }

    return env->NewStringUTF(result.c_str());
}

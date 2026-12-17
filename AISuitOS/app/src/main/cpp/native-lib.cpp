#include <jni.h>
#include <android/log.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cstring>
#include <fstream>
#include <string>

#define LOG_TAG "AiSuitNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace {

const size_t kMaxOutput = 64 * 1024;

// JNI NewStringUTF needs valid (modified) UTF-8: keep valid 1-3 byte sequences, replace the rest.
std::string sanitizeUtf8(const std::string &in) {
    std::string out;
    out.reserve(in.size());
    size_t i = 0;
    const size_t n = in.size();
    while (i < n) {
        unsigned char c = static_cast<unsigned char>(in[i]);
        if (c < 0x80) {
            out += (c == 0) ? ' ' : static_cast<char>(c);
            i++;
        } else if (c >= 0xC2 && c <= 0xDF && i + 1 < n &&
                   (static_cast<unsigned char>(in[i + 1]) & 0xC0) == 0x80) {
            out.append(in, i, 2);
            i += 2;
        } else if (c >= 0xE0 && c <= 0xEF && i + 2 < n &&
                   (static_cast<unsigned char>(in[i + 1]) & 0xC0) == 0x80 &&
                   (static_cast<unsigned char>(in[i + 2]) & 0xC0) == 0x80) {
            unsigned char c1 = static_cast<unsigned char>(in[i + 1]);
            if ((c == 0xE0 && c1 < 0xA0) || (c == 0xED && c1 >= 0xA0)) {
                out += '?';
                i++;
            } else {
                out.append(in, i, 3);
                i += 3;
            }
        } else {
            out += '?';
            i++;
        }
    }
    return out;
}

std::string toStd(JNIEnv *env, jstring s) {
    if (s == nullptr) return "";
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string r(c != nullptr ? c : "");
    if (c != nullptr) env->ReleaseStringUTFChars(s, c);
    return r;
}

bool isBlocked(const std::string &cmd) {
    static const char *kBlocked[] = {"reboot", "shutdown", "mkfs", "rm -rf /*", ":(){", "dd if="};
    for (const char *b : kBlocked) {
        if (cmd.find(b) != std::string::npos) return true;
    }
    // "rm -rf /" followed by space or end of string
    size_t pos = cmd.find("rm -rf /");
    while (pos != std::string::npos) {
        size_t after = pos + 8;
        if (after >= cmd.size() || cmd[after] == ' ') return true;
        pos = cmd.find("rm -rf /", pos + 1);
    }
    return false;
}

std::string runCommand(const std::string &command, const std::string &workDir, int timeoutSec) {
    if (isBlocked(command)) return "[native] command blocked by sandbox policy";

    int fds[2];
    if (pipe(fds) != 0) {
        return std::string("[native] pipe failed: ") + strerror(errno);
    }

    pid_t pid = fork();
    if (pid < 0) {
        close(fds[0]);
        close(fds[1]);
        return std::string("[native] fork failed: ") + strerror(errno);
    }

    if (pid == 0) {
        // child: async-signal-safe calls only
        setsid();
        dup2(fds[1], STDOUT_FILENO);
        dup2(fds[1], STDERR_FILENO);
        close(fds[0]);
        close(fds[1]);
        int devnull = open("/dev/null", O_RDONLY);
        if (devnull >= 0) {
            dup2(devnull, STDIN_FILENO);
            close(devnull);
        }
        if (!workDir.empty() && chdir(workDir.c_str()) != 0) _exit(126);
        execl("/system/bin/sh", "sh", "-c", command.c_str(), static_cast<char *>(nullptr));
        _exit(127);
    }

    close(fds[1]);

    std::string out;
    bool timedOut = false;
    bool truncated = false;
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(timeoutSec);
    char buf[4096];

    while (true) {
        long remain = static_cast<long>(std::chrono::duration_cast<std::chrono::milliseconds>(
                deadline - std::chrono::steady_clock::now()).count());
        if (remain <= 0) {
            timedOut = true;
            break;
        }
        struct pollfd pfd;
        pfd.fd = fds[0];
        pfd.events = POLLIN;
        pfd.revents = 0;
        int pr = poll(&pfd, 1, static_cast<int>(std::min<long>(remain, 500)));
        if (pr < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (pr == 0) continue;
        ssize_t r = read(fds[0], buf, sizeof(buf));
        if (r > 0) {
            if (out.size() < kMaxOutput) {
                out.append(buf, static_cast<size_t>(r));
            } else {
                truncated = true;
            }
        } else if (r == 0) {
            break;
        } else if (errno != EINTR && errno != EAGAIN) {
            break;
        }
    }

    close(fds[0]);

    if (timedOut) {
        kill(-pid, SIGKILL);
        kill(pid, SIGKILL);
    }

    int status = 0;
    bool reaped = false;
    for (int i = 0; i < 40; ++i) {
        pid_t w = waitpid(pid, &status, WNOHANG);
        if (w == pid) {
            reaped = true;
            break;
        }
        if (w < 0 && errno != EINTR) {
            reaped = true;
            break;
        }
        usleep(50 * 1000);
    }
    if (!reaped) {
        kill(-pid, SIGKILL);
        kill(pid, SIGKILL);
        waitpid(pid, &status, 0);
        timedOut = true;
    }

    if (truncated) out += "\n[output truncated]";
    if (timedOut) out += "\n[timeout after " + std::to_string(timeoutSec) + "s]";
    else if (WIFEXITED(status) && WEXITSTATUS(status) != 0)
        out += "\n[exit " + std::to_string(WEXITSTATUS(status)) + "]";
    else if (WIFSIGNALED(status))
        out += "\n[signal " + std::to_string(WTERMSIG(status)) + "]";

    return sanitizeUtf8(out);
}

std::string fileStats(const std::string &path) {
    struct stat st;
    if (stat(path.c_str(), &st) != 0) return "{\"exists\":false}";
    long long lines = 0;
    bool binary = false;
    const bool isDir = S_ISDIR(st.st_mode);
    if (S_ISREG(st.st_mode)) {
        std::ifstream f(path, std::ios::binary);
        char buf[8192];
        size_t total = 0;
        while (f && total < 4 * 1024 * 1024) {
            f.read(buf, sizeof(buf));
            std::streamsize n = f.gcount();
            if (n <= 0) break;
            for (std::streamsize i = 0; i < n; ++i) {
                if (buf[i] == '\n') lines++;
                if (buf[i] == 0 && total + static_cast<size_t>(i) < 8192) binary = true;
            }
            total += static_cast<size_t>(n);
        }
    }
    return std::string("{\"exists\":true,\"size\":") + std::to_string(static_cast<long long>(st.st_size)) +
           ",\"lines\":" + std::to_string(lines) +
           ",\"binary\":" + (binary ? "true" : "false") +
           ",\"dir\":" + (isDir ? "true" : "false") + "}";
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_aisuit_os_NativeBridge_nativeExec(JNIEnv *env, jobject /*thiz*/, jstring command,
                                           jstring workDir, jint timeoutSec) {
    std::string cmd = toStd(env, command);
    std::string dir = toStd(env, workDir);
    int t = static_cast<int>(timeoutSec);
    if (t < 1) t = 1;
    if (t > 120) t = 120;
    std::string result = runCommand(cmd, dir, t);
    return env->NewStringUTF(result.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_aisuit_os_NativeBridge_nativeFileStats(JNIEnv *env, jobject /*thiz*/, jstring path) {
    std::string result = sanitizeUtf8(fileStats(toStd(env, path)));
    return env->NewStringUTF(result.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_aisuit_os_NativeBridge_nativeVersion(JNIEnv *env, jobject /*thiz*/) {
    LOGI("AI Suit native engine queried");
    return env->NewStringUTF("AI Suit native engine 1.0 (C++17, fork/exec sandbox)");
}

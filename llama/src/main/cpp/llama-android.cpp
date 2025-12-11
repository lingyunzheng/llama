#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <cstring>
#include <mutex>
#include <map>
#include <iostream>

// 引入核心头文件
#include "llama.h"
#include "common.h"
#include "clip.h"
#include "llava.h"

#define TAG "LlamaAndroid"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

struct LLaVAInstance {
    llama_model* model = nullptr;
    llama_context* ctx_llama = nullptr;
    struct clip_ctx* ctx_clip = nullptr;
    struct llama_sampler * sampler = nullptr;
};

static std::map<std::string, LLaVAInstance*> g_instances;
static std::mutex g_mutex;

std::string jstring2string(JNIEnv *env, jstring jStr) {
    if (!jStr) return "";
    const char *cstr = env->GetStringUTFChars(jStr, nullptr);
    std::string str(cstr);
    env->ReleaseStringUTFChars(jStr, cstr);
    return str;
}

// 辅助函数：初始化采样链 (包含重复惩罚！)
struct llama_sampler * init_sampler(float temp, float top_p, int top_k, float repeat_penalty) {
    llama_sampler_chain_params params = llama_sampler_chain_default_params();
    struct llama_sampler * chain = llama_sampler_chain_init(params);

    // 1. 添加重复惩罚 (关键修复)
    if (repeat_penalty != 1.0f) {
        llama_sampler_chain_add(chain, llama_sampler_init_penalties(
                -1,             // penalty_last_n (-1 = context size, 即检查整个上下文)
                repeat_penalty, // penalty_repeat
                0.0f,           // penalty_freq
                0.0f            // penalty_present
        ));
    }

    llama_sampler_chain_add(chain, llama_sampler_init_top_k(top_k));
    llama_sampler_chain_add(chain, llama_sampler_init_top_p(top_p, 1));
    llama_sampler_chain_add(chain, llama_sampler_init_temp(temp));
    llama_sampler_chain_add(chain, llama_sampler_init_dist(1234));

    return chain;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_llama_LLamaAndroid_loadModelInstance(
        JNIEnv *env, jobject,
        jstring jInstanceId,
        jstring jModelPath,
        jstring jMmprojPath) {

    std::lock_guard<std::mutex> lock(g_mutex);

    std::string instanceId = jstring2string(env, jInstanceId);
    std::string modelPath = jstring2string(env, jModelPath);
    std::string mmprojPath = jstring2string(env, jMmprojPath);

    LOGI("Loading model: %s", modelPath.c_str());

    llama_backend_init();

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;
    model_params.use_mmap = true;

    llama_model* model = llama_model_load_from_file(modelPath.c_str(), model_params);
    if (!model) {
        LOGE("Failed to load LLM model");
        return JNI_FALSE;
    }

    struct clip_ctx* ctx_clip = nullptr;
    if (!mmprojPath.empty()) {
        ctx_clip = clip_model_load(mmprojPath.c_str(), 1);
    }

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = 4096; // 增加上下文以支持长思考
    ctx_params.n_batch = 512;

    llama_context* ctx_llama = llama_init_from_model(model, ctx_params);
    if (!ctx_llama) {
        LOGE("Failed to create llama context");
        if (ctx_clip) clip_free(ctx_clip);
        llama_model_free(model);
        return JNI_FALSE;
    }

    LLaVAInstance* instance = new LLaVAInstance();
    instance->model = model;
    instance->ctx_llama = ctx_llama;
    instance->ctx_clip = ctx_clip;
    instance->sampler = nullptr;

    g_instances[instanceId] = instance;

    LOGI("Model loaded successfully (Instance ID: %s)", instanceId.c_str());
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_llama_LLamaAndroid_generateStreamingInstance(
        JNIEnv *env, jobject,
        jstring jInstanceId,
        jstring jPrompt,
        jstring jImagePath,
        jint maxTokens,
        jfloat temperature,
        jfloat topP,
        jint topK,
        jfloat repeatPenalty, // ✅ 新增参数
        jobject callback) {

    std::string instanceId = jstring2string(env, jInstanceId);
    std::string prompt = jstring2string(env, jPrompt);

    std::lock_guard<std::mutex> lock(g_mutex);

    if (g_instances.find(instanceId) == g_instances.end()) {
        LOGE("Instance not found");
        return;
    }

    LLaVAInstance* instance = g_instances[instanceId];
    llama_context* ctx = instance->ctx_llama;
    llama_model* model = instance->model;
    const struct llama_vocab * vocab = llama_model_get_vocab(model);

    jclass callbackClass = env->GetObjectClass(callback);
    jmethodID onTokenMethod = env->GetMethodID(callbackClass, "onToken", "(Ljava/lang/String;I)V");

    if (instance->sampler) {
        llama_sampler_free(instance->sampler);
    }
    // ✅ 传入 repeatPenalty
    instance->sampler = init_sampler(temperature, topP, topK, repeatPenalty);

    // Tokenize
    std::vector<llama_token> tokens_list;
    // 使用 true (add_special) 确保 <|im_start|> 等不被过滤
    int n_tokens = -llama_tokenize(vocab, prompt.c_str(), prompt.length(), NULL, 0, true, true);
    tokens_list.resize(n_tokens);
    llama_tokenize(vocab, prompt.c_str(), prompt.length(), tokens_list.data(), tokens_list.size(), true, true);

    // Batch Process
    llama_batch batch = llama_batch_init(2048, 0, 1); // 增加 batch 大小
    for (size_t i = 0; i < tokens_list.size(); i++) {
        batch.token[batch.n_tokens] = tokens_list[i];
        batch.pos[batch.n_tokens] = i;
        batch.n_seq_id[batch.n_tokens] = 1;
        batch.seq_id[batch.n_tokens][0] = 0;
        batch.logits[batch.n_tokens] = false;
        batch.n_tokens++;
    }
    batch.logits[batch.n_tokens - 1] = true;

    if (llama_decode(ctx, batch) != 0) {
        LOGE("llama_decode failed");
        llama_batch_free(batch);
        return;
    }

    int n_cur = batch.n_tokens;
    int n_decode = 0;

    while (n_decode < maxTokens) {
        llama_token new_token_id = llama_sampler_sample(instance->sampler, ctx, -1);
        llama_sampler_accept(instance->sampler, new_token_id);

        if (llama_vocab_is_eog(vocab, new_token_id)) {
            break;
        }

        // ✅ 正确处理特殊符号转字符串
        char buf[256];
        // 第 5 个参数 special=true，确保特殊 token 如 <think> 能被转成字符串返回
        int n = llama_token_to_piece(vocab, new_token_id, buf, sizeof(buf), 0, true);

        if (n < 0) {
            // Buffer 太小或其他错误，忽略
            continue;
        }
        std::string tokenStr(buf, n);

        jstring jToken = env->NewStringUTF(tokenStr.c_str());
        env->CallVoidMethod(callback, onTokenMethod, jToken, 0);
        env->DeleteLocalRef(jToken);

        // 重置 batch
        batch.n_tokens = 0;
        batch.token[0] = new_token_id;
        batch.pos[0] = n_cur;
        batch.n_seq_id[0] = 1;
        batch.seq_id[0][0] = 0;
        batch.logits[0] = true;
        batch.n_tokens = 1;

        n_cur++;
        n_decode++;

        if (llama_decode(ctx, batch) != 0) break;
    }

    jstring jDone = env->NewStringUTF("DONE");
    env->CallVoidMethod(callback, onTokenMethod, jDone, 0);
    env->DeleteLocalRef(jDone);

    llama_batch_free(batch);
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_llama_LLamaAndroid_freeInstance(JNIEnv *env, jobject, jstring jInstanceId) {
    std::string instanceId = jstring2string(env, jInstanceId);
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_instances.find(instanceId) != g_instances.end()) {
        LLaVAInstance* instance = g_instances[instanceId];
        if (instance->sampler) llama_sampler_free(instance->sampler);
        if (instance->ctx_llama) llama_free(instance->ctx_llama);
        if (instance->ctx_clip) clip_free(instance->ctx_clip);
        if (instance->model) llama_model_free(instance->model);
        delete instance;
        g_instances.erase(instanceId);
        LOGI("Instance freed");
    }
}

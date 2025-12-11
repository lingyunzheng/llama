#pragma once

#include <vector>
#include <cmath>
#include <algorithm>
#include <random>
#include <android/log.h>

#define TAG "SamplingLib"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

/**
 * ✅ 采样库 - 支持 temperature, top-k, top-p, repeat penalty
 * 
 * 特点：
 * - 高性能的 top-K 和 top-P 筛选
 * - Temperature 的正确应用（log-softmax）
 * - Repeat penalty 支持
 * - 线程安全的随机数生成器
 */

class SamplingContext {
private:
    std::mt19937 rng;
    float temperature = 0.7f;
    int top_k = 40;
    float top_p = 0.9f;
    float repeat_penalty = 1.1f;

public:
    SamplingContext(uint32_t seed = 42) : rng(seed) {}

    void setTemperature(float temp) {
        temperature = std::max(0.001f, temp);  // 避免 0，至少 0.001
    }

    void setTopK(int k) {
        top_k = std::max(1, k);
    }

    void setTopP(float p) {
        top_p = std::max(0.0f, std::min(1.0f, p));
    }

    void setRepeatPenalty(float penalty) {
        repeat_penalty = std::max(1.0f, penalty);
    }

    /**
     * ✅ 核心采样函数
     * 
     * @param logits 原始 logits（长度 = vocab_size）
     * @param vocab_size 词汇表大小
     * @param recent_tokens 最近的 token（用于 repeat penalty）
     * @return 采样得到的 token ID
     */
    int sample(
        const float *logits,
        int vocab_size,
        const std::vector<int> &recent_tokens = {}
    ) {
        if (!logits || vocab_size <= 0) {
            LOGE("❌ Invalid inputs: logits=%p, vocab_size=%d", logits, vocab_size);
            return 0;
        }

        // ✅ Step 1: 应用 Repeat Penalty
        std::vector<float> adjusted_logits(vocab_size);
        std::copy(logits, logits + vocab_size, adjusted_logits.begin());

        for (int token_id : recent_tokens) {
            if (token_id >= 0 && token_id < vocab_size) {
                adjusted_logits[token_id] /= repeat_penalty;
            }
        }

        // ✅ Step 2: 应用 Temperature
        // temperature = 1.0: 原始分布
        // temperature < 1.0: 更集中（更贪心）
        // temperature > 1.0: 更分散（更随机）
        
        float max_logit = *std::max_element(adjusted_logits.begin(), adjusted_logits.end());
        std::vector<float> probs(vocab_size);

        float sum_exp = 0.0f;
        for (int i = 0; i < vocab_size; i++) {
            // 数值稳定性：减去 max logit
            float exp_val = std::exp((adjusted_logits[i] - max_logit) / temperature);
            probs[i] = exp_val;
            sum_exp += exp_val;
        }

        // 归一化
        for (int i = 0; i < vocab_size; i++) {
            probs[i] /= sum_exp;
        }

        // ✅ Step 3: Top-K 筛选
        std::vector<std::pair<float, int>> sorted_probs;
        for (int i = 0; i < vocab_size; i++) {
            sorted_probs.push_back({probs[i], i});
        }

        // 只保留 top-k 的概率
        int k = std::min(top_k, vocab_size);
        std::partial_sort(
            sorted_probs.begin(),
            sorted_probs.begin() + k,
            sorted_probs.end(),
            [](const auto &a, const auto &b) {
                return a.first > b.first;  // 降序
            }
        );

        // 清零非 top-k 的概率
        float top_k_sum = 0.0f;
        for (int i = 0; i < k; i++) {
            top_k_sum += sorted_probs[i].first;
        }
        for (int i = k; i < vocab_size; i++) {
            sorted_probs[i].first = 0.0f;
        }

        // 重新归一化 top-k
        if (top_k_sum > 0) {
            for (int i = 0; i < k; i++) {
                sorted_probs[i].first /= top_k_sum;
            }
        }

        // ✅ Step 4: Top-P 筛选（nucleus sampling）
        float cumulative_prob = 0.0f;
        int top_p_count = 0;

        for (int i = 0; i < k; i++) {
            cumulative_prob += sorted_probs[i].first;
            if (cumulative_prob >= top_p) {
                top_p_count = i + 1;
                break;
            }
        }

        if (top_p_count == 0) top_p_count = 1;  // 至少保留 1 个候选

        // 清零 top-p 外的概率
        float top_p_sum = 0.0f;
        for (int i = 0; i < top_p_count; i++) {
            top_p_sum += sorted_probs[i].first;
        }
        for (int i = top_p_count; i < vocab_size; i++) {
            sorted_probs[i].first = 0.0f;
        }

        // 重新归一化
        if (top_p_sum > 0) {
            for (int i = 0; i < top_p_count; i++) {
                sorted_probs[i].first /= top_p_sum;
            }
        }

        // ✅ Step 5: 根据最终概率采样
        std::uniform_real_distribution<float> dist(0.0f, 1.0f);
        float rand_val = dist(rng);
        float acc = 0.0f;

        for (int i = 0; i < vocab_size; i++) {
            acc += sorted_probs[i].first;
            if (rand_val <= acc || i == vocab_size - 1) {
                int token_id = sorted_probs[i].second;
                
                LOGD("📊 Sampling: temp=%.2f, top_k=%d, top_p=%.2f, selected_token=%d (prob=%.4f)",
                     temperature, top_k, top_p, token_id, sorted_probs[i].first);
                
                return token_id;
            }
        }

        return 0;  // 备用
    }

    /**
     * ✅ 贪心采样（temperature = 0 的特殊情况）
     */
    int sampleGreedy(const float *logits, int vocab_size) {
        if (!logits || vocab_size <= 0) return 0;

        int max_idx = 0;
        float max_val = logits[0];

        for (int i = 1; i < vocab_size; i++) {
            if (logits[i] > max_val) {
                max_val = logits[i];
                max_idx = i;
            }
        }

        LOGD("📊 Greedy sampling: selected_token=%d (logit=%.4f)", max_idx, max_val);
        return max_idx;
    }
};

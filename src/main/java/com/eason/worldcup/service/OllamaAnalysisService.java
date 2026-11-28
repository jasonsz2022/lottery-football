package com.eason.worldcup.service;

import com.eason.worldcup.model.AiMatchAnalysisRequest;
import com.eason.worldcup.model.AiMatchAnalysisResponse;
import com.eason.worldcup.model.HeadToHeadOverviewResponse;
import com.eason.worldcup.model.MatchPredictionResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.client.SimpleClientHttpRequestFactory;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class OllamaAnalysisService {

    private static final String SYSTEM_PROMPT = """
            你是一名严谨的足球数据分析助手。你必须只依据用户提供的比赛信息、Java模型概率和历史交锋数据进行分析。
            不得虚构伤停、首发、战术安排、天气、新闻、球队排名或任何未提供的数据；缺少信息时明确说明。
            Java模型给出的概率是统计模型估计，不是确定结果，也不代表真实发生概率已经得到保证。
            不得把概率最高的选项描述为稳胆，不得承诺盈利，不得把分析包装成投注建议。
            请使用简体中文，按以下结构输出：
            一、比赛概况
            二、模型数据解读（说明期望进球、胜平负概率及模型间差异）
            三、可能的比赛走势
            四、值得关注的比分与总进球区间
            五、风险因素与数据局限
            六、综合判断
            观点必须与输入数据一致。概率请保留两位小数；如果数据没有提供，不要自行补数。
            """;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String model;
    private final String baseUrl;
    private final boolean enabled;

    public OllamaAnalysisService(
            ObjectMapper objectMapper,
            @Value("${ollama.base-url:http://127.0.0.1:11434}") String baseUrl,
            @Value("${ollama.model:qwen3:8b}") String model,
            @Value("${ollama.enabled:true}") boolean enabled,
            @Value("${ollama.connect-timeout-seconds:5}") long connectTimeoutSeconds,
            @Value("${ollama.read-timeout-seconds:240}") long readTimeoutSeconds) {
        this.objectMapper = objectMapper;
        this.model = model;
        this.baseUrl = baseUrl;
        this.enabled = enabled;

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(Math.max(1, connectTimeoutSeconds)));
        requestFactory.setReadTimeout(Duration.ofSeconds(Math.max(10, readTimeoutSeconds)));
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    public AiMatchAnalysisResponse analyze(AiMatchAnalysisRequest request) {
        if (!enabled) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "本地 AI 分析功能已关闭");
        }
        if (request == null || request.getMatch() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少比赛预测数据");
        }

        MatchPredictionResponse match = request.getMatch();
        if (isBlank(match.getHomeTeamCn()) || isBlank(match.getAwayTeamCn())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "比赛双方球队名称不完整");
        }

        String userPrompt = buildUserPrompt(request);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("stream", false);
        payload.put("think", false);
        payload.put("messages", List.of(
                Map.of("role", "system", "content", SYSTEM_PROMPT),
                Map.of("role", "user", "content", userPrompt)));
        payload.put("options", Map.of("temperature", 0.25));

        try {
            Map<?, ?> response = restClient.post()
                    .uri("/api/chat")
                    .body(payload)
                    .retrieve()
                    .body(Map.class);
            Object messageValue = response == null ? null : response.get("message");
            if (!(messageValue instanceof Map<?, ?> message)) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Ollama 返回内容格式不正确");
            }
            Object contentValue = message.get("content");
            if (!(contentValue instanceof String analysis) || analysis.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Ollama 未返回有效分析内容");
            }
            return new AiMatchAnalysisResponse(model, analysis.trim());
        } catch (ResourceAccessException ex) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "无法连接本地 Ollama，请确认 Ollama 已启动并监听 " + baseUrl,
                    ex);
        } catch (RestClientResponseException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Ollama 请求失败，HTTP 状态码：" + ex.getStatusCode().value(),
                    ex);
        }
    }

    private String buildUserPrompt(AiMatchAnalysisRequest request) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("分析模式", "before".equalsIgnoreCase(request.getModelMode()) ? "赛前基础模型" : "动态调整模型");
        Map<String, Object> matchData = objectMapper.convertValue(request.getMatch(), Map.class);
        // Keep this endpoint strictly pre-match: omit actual result/status fields from model input.
        matchData.remove("scoreText");
        matchData.remove("status");
        matchData.remove("modelRemark");
        input.put("比赛预测", matchData);

        HeadToHeadOverviewResponse context = request.getContext();
        if (context == null) {
            input.put("双方近期战绩及历史交锋", "未提供");
        } else {
            Map<String, Object> history = new LinkedHashMap<>();
            history.put("主队近期比赛", context.getHomeRecentMatches());
            history.put("双方历史交锋", context.getHeadToHeadMatches());
            history.put("客队近期比赛", context.getAwayRecentMatches());
            input.put("双方近期战绩及历史交锋", history);
        }

        try {
            return "请分析以下比赛。输入数据是唯一事实依据：\n" + objectMapper.writeValueAsString(input);
        } catch (JsonProcessingException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "整理比赛分析数据失败", ex);
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}

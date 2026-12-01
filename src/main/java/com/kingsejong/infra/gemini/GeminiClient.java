package com.kingsejong.infra.gemini;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Gemini로 콘텐츠의 영어 번역·뜻을 만든다 (자막 줄 번역 + 난이도별 쓸 글 뜻). 콘텐츠 하나에 한 번 부른다.
 * 키는 app.gemini.api-key (환경 변수 GEMINI_API_KEY, 엔진과 같은 키). 키가 없으면 꺼진다.
 *
 * 번역은 있으면 좋은 값이라 부르는 쪽을 실패시키지 않는다: 키가 없거나, 연결·시간 초과·오류 응답·모양이 틀린 응답이면
 * WARN 로그만 남기고 Optional.empty(). 키는 헤더(x-goog-api-key)로만 보내고 로그에 남기지 않는다.
 */
@Slf4j
@Component
public class GeminiClient {

    /** content_lines.translation 칸 크기. */
    public static final int MAX_TRANSLATION = 300;
    /** content_tasks.meaning 칸 크기. */
    public static final int MAX_MEANING = 100;
    private static final int MAX_LOG_BODY = 300;

    private static final String INSTRUCTION = """
            You translate Korean K-pop lyrics and K-drama lines for English-speaking learners of Korean.
            Input JSON: "lines" are the consecutive subtitle lines of one short clip, in order.
            "targets" are words or phrases from those lines that the learner will practice writing.
            Return JSON {"lines": [...], "meanings": [...]}:
            - "lines": exactly %d strings. A natural English translation of each input line, same order, one per line.
              Use the surrounding lines as context, but do not merge or split lines. Keep each under 200 characters.
            - "meanings": exactly %d strings, one per target, same order.
              For a single word, a short dictionary-style gloss that fits how it is used in the lines (e.g. "dawn, daybreak").
              For a phrase or sentence, a natural English translation that fits the context. Keep each under 80 characters.
            Plain English only: no Korean, no romanization, no quotes around the text, no notes.
            """;

    private final RestClient restClient;
    private final String apiKey;
    private final String model;
    private final ObjectMapper objectMapper;

    public GeminiClient(@Value("${app.gemini.base-url:https://generativelanguage.googleapis.com}") String baseUrl,
                        @Value("${app.gemini.api-key:}") String apiKey,
                        @Value("${app.gemini.model:gemini-3.5-flash-lite}") String model,
                        @Value("${app.gemini.timeout:20s}") Duration timeout,
                        ObjectMapper objectMapper) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(timeout);
        this.restClient = RestClient.builder().baseUrl(baseUrl.replaceAll("/+$", "")).requestFactory(factory).build();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model;
        this.objectMapper = objectMapper;
    }

    /** 번역 결과. lines는 넣은 줄과, meanings는 넣은 쓸 글과 같은 순서·같은 개수. */
    public record Translation(List<String> lines, List<String> meanings) {
    }

    public boolean isEnabled() {
        return !apiKey.isEmpty();
    }

    /**
     * 자막 줄(순서대로)과 쓸 글을 영어로. 줄은 문맥이 되므로 이미 번역이 있는 줄도 같이 넣는다.
     * 안 되면 Optional.empty() (예외를 던지지 않음).
     */
    public Optional<Translation> translate(List<String> lines, List<String> targets) {
        if (!isEnabled()) {
            log.warn("Gemini translation skipped: GEMINI_API_KEY is not set");
            return Optional.empty();
        }
        if (lines.isEmpty() && targets.isEmpty()) {
            return Optional.of(new Translation(List.of(), List.of()));
        }
        try {
            JsonNode body = restClient.post()
                    .uri("/v1beta/models/{model}:generateContent", model)
                    .header("x-goog-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request(lines, targets))
                    .retrieve()
                    .body(JsonNode.class);
            Optional<Translation> result = parse(body, lines.size(), targets.size());
            if (result.isEmpty()) {
                log.warn("Gemini returned an unexpected translation: {}", shorten(String.valueOf(body)));
            }
            return result;
        } catch (RestClientResponseException e) {
            log.warn("Gemini translation error {}: {}", e.getStatusCode(), shorten(e.getResponseBodyAsString()));
        } catch (RuntimeException e) {
            // 연결 실패·시간 초과·JSON이 아닌 응답 등
            log.warn("Gemini translation failed: {}", e.getMessage());
        }
        return Optional.empty();
    }

    private ObjectNode request(List<String> lines, List<String> targets) {
        ObjectNode input = objectMapper.createObjectNode();
        lines.forEach(input.putArray("lines")::add);
        targets.forEach(input.putArray("targets")::add);

        ObjectNode root = objectMapper.createObjectNode();
        root.putObject("systemInstruction").putArray("parts").addObject()
                .put("text", INSTRUCTION.formatted(lines.size(), targets.size()));
        ObjectNode content = root.putArray("contents").addObject().put("role", "user");
        content.putArray("parts").addObject().put("text", input.toString());

        ObjectNode config = root.putObject("generationConfig");
        config.put("responseMimeType", "application/json");
        config.put("temperature", 0.2);
        ObjectNode schema = config.putObject("responseSchema").put("type", "OBJECT");
        ObjectNode properties = schema.putObject("properties");
        properties.putObject("lines").put("type", "ARRAY").putObject("items").put("type", "STRING");
        properties.putObject("meanings").put("type", "ARRAY").putObject("items").put("type", "STRING");
        schema.putArray("required").add("lines").add("meanings");
        return root;
    }

    /** 응답의 글(JSON)을 꺼내 모양을 확인한다. 개수가 다르거나 빈 값이 하나라도 있으면 전부 버린다. */
    Optional<Translation> parse(JsonNode body, int lineCount, int targetCount) {
        if (body == null) {
            return Optional.empty();
        }
        StringBuilder text = new StringBuilder();
        for (JsonNode part : body.path("candidates").path(0).path("content").path("parts")) {
            if (!part.path("thought").asBoolean(false) && part.path("text").isTextual()) {
                text.append(part.get("text").asText());
            }
        }
        JsonNode json;
        try {
            json = objectMapper.readTree(stripFence(text.toString()));
        } catch (Exception e) {
            return Optional.empty();
        }
        if (json == null) {
            return Optional.empty();
        }
        Optional<List<String>> lines = strings(json.path("lines"), lineCount, MAX_TRANSLATION);
        Optional<List<String>> meanings = strings(json.path("meanings"), targetCount, MAX_MEANING);
        if (lines.isEmpty() || meanings.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Translation(lines.get(), meanings.get()));
    }

    private static Optional<List<String>> strings(JsonNode array, int count, int max) {
        if (!(array instanceof ArrayNode) || array.size() != count) {
            return Optional.empty();
        }
        List<String> values = new ArrayList<>();
        for (JsonNode node : array) {
            if (!node.isTextual() || node.asText().isBlank()) {
                return Optional.empty();
            }
            values.add(fit(node.asText().strip(), max));
        }
        return Optional.of(values);
    }

    /** 모델이 ```json 으로 감싸 보내는 경우가 있어서 벗긴다. */
    private static String stripFence(String text) {
        String t = text.strip();
        if (t.startsWith("```")) {
            t = t.replaceFirst("^```[a-zA-Z]*\\s*", "").replaceFirst("\\s*```$", "");
        }
        return t;
    }

    /** DB 칸보다 길면 단어 단위로 자른다 (공백이 없으면 그냥 자름). */
    static String fit(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        int cut = text.lastIndexOf(' ', max);
        return (cut > 0 ? text.substring(0, cut) : text.substring(0, max)).strip();
    }

    private static String shorten(String text) {
        if (text == null) {
            return null;
        }
        return text.length() > MAX_LOG_BODY ? text.substring(0, MAX_LOG_BODY) + "..." : text;
    }
}

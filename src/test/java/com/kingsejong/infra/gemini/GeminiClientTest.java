package com.kingsejong.infra.gemini;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** 가짜 Gemini(generateContent)로 클라이언트 동작 확인. 실패는 전부 빈 결과 (예외 없음). */
class GeminiClientTest {

    private static final String KEY = "test-gemini-key";

    private HttpServer server;
    private String base;
    private volatile int status = 200;
    private volatile String answer;
    private volatile String receivedKey;
    private volatile String receivedPath;
    private volatile String receivedBody;
    private final AtomicInteger calls = new AtomicInteger();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/v1beta/models", ex -> {
            calls.incrementAndGet();
            receivedKey = ex.getRequestHeaders().getFirst("x-goog-api-key");
            receivedPath = ex.getRequestURI().getPath();
            receivedBody = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            respond(ex, status, status != 200 ? "{\"error\":{\"code\":" + status + ",\"message\":\"boom\"}}" : answer);
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }

    /** Gemini 응답 모양: candidates[0].content.parts[0].text 에 JSON 글. */
    private static String gemini(String json) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        return mapper.writeValueAsString(mapper.createObjectNode().set("candidates", mapper.createArrayNode().add(
                mapper.createObjectNode().set("content", mapper.createObjectNode().set("parts",
                        mapper.createArrayNode().add(mapper.createObjectNode().put("text", json)))))));
    }

    private GeminiClient client(String key) {
        return new GeminiClient(base, key, "gemini-test", Duration.ofSeconds(5), new ObjectMapper());
    }

    @Test
    void 줄_번역과_뜻을_같은_순서로_돌려준다() throws IOException {
        answer = gemini("{\"lines\":[\" I waited for you again today \",\"I really missed you\"],"
                + "\"meanings\":[\"today\",\"I missed you\",\"I waited for you again today\"]}");
        GeminiClient.Translation t = client(KEY).translate(List.of("오늘도 너를 기다렸어", "보고 싶었어 정말로"),
                List.of("오늘", "보고 싶었어", "오늘도 너를 기다렸어")).orElseThrow();

        assertThat(t.lines()).containsExactly("I waited for you again today", "I really missed you");
        assertThat(t.meanings()).containsExactly("today", "I missed you", "I waited for you again today");
        assertThat(receivedKey).isEqualTo(KEY);
        assertThat(receivedPath).isEqualTo("/v1beta/models/gemini-test:generateContent");
        assertThat(receivedBody).contains("\"responseMimeType\":\"application/json\"").contains("오늘도 너를 기다렸어")
                .doesNotContain(KEY);
    }

    @Test
    void 코드_블록으로_감싸도_읽고_긴_값은_DB_칸에_맞게_자른다() throws IOException {
        String longLine = "word ".repeat(100).trim(); // 499자
        answer = gemini("```json\n{\"lines\":[\"" + longLine + "\"],\"meanings\":[\"dawn, daybreak\"]}\n```");
        GeminiClient.Translation t = client(KEY).translate(List.of("새벽"), List.of("새벽")).orElseThrow();
        assertThat(t.lines().get(0)).hasSizeLessThanOrEqualTo(GeminiClient.MAX_TRANSLATION).endsWith("word");
        assertThat(t.meanings()).containsExactly("dawn, daybreak");
    }

    @Test
    void JSON이_아니면_빈_결과() throws IOException {
        answer = gemini("Sure! Here is the translation: today");
        assertThat(client(KEY).translate(List.of("오늘"), List.of("오늘"))).isEmpty();
        answer = "<html>not json</html>";
        assertThat(client(KEY).translate(List.of("오늘"), List.of("오늘"))).isEmpty();
    }

    @Test
    void 개수가_다르거나_빈_값이_있으면_빈_결과() throws IOException {
        answer = gemini("{\"lines\":[\"one\"],\"meanings\":[\"a\",\"b\",\"c\"]}");
        assertThat(client(KEY).translate(List.of("하나", "둘"), List.of("가", "나", "다"))).isEmpty();
        answer = gemini("{\"lines\":[\"one\",\"two\"],\"meanings\":[\"a\",\" \",\"c\"]}");
        assertThat(client(KEY).translate(List.of("하나", "둘"), List.of("가", "나", "다"))).isEmpty();
        answer = gemini("{\"lines\":[\"one\",2],\"meanings\":[\"a\",\"b\",\"c\"]}");
        assertThat(client(KEY).translate(List.of("하나", "둘"), List.of("가", "나", "다"))).isEmpty();
    }

    @Test
    void HTTP_오류나_연결_실패면_빈_결과() {
        status = 429;
        assertThat(client(KEY).translate(List.of("오늘"), List.of("오늘"))).isEmpty();
        status = 500;
        assertThat(client(KEY).translate(List.of("오늘"), List.of("오늘"))).isEmpty();
        GeminiClient down = new GeminiClient("http://127.0.0.1:1", KEY, "gemini-test", Duration.ofSeconds(1), new ObjectMapper());
        assertThat(down.translate(List.of("오늘"), List.of("오늘"))).isEmpty();
    }

    @Test
    void 키가_없으면_부르지_않고_빈_결과() {
        GeminiClient off = client("");
        assertThat(off.isEnabled()).isFalse();
        assertThat(off.translate(List.of("오늘"), List.of("오늘"))).isEmpty();
        assertThat(client(" ").isEnabled()).isFalse();
        assertThat(calls.get()).isZero();
    }
}

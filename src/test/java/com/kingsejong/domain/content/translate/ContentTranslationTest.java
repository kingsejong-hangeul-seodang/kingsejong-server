package com.kingsejong.domain.content.translate;

import com.fasterxml.jackson.databind.JsonNode;
import com.kingsejong.domain.content.entity.Content;
import com.kingsejong.domain.content.repository.ContentRepository;
import com.kingsejong.domain.content.seed.ContentSeeder;
import com.kingsejong.global.common.Stage;
import com.kingsejong.infra.gemini.GeminiClient;
import com.kingsejong.infra.youtube.YoutubeClient;
import com.kingsejong.infra.youtube.YoutubeVideo;
import com.kingsejong.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 영어 번역·뜻 자동 채우기 (유튜브 만들기 + 관리자 채우기). 유튜브·Gemini는 가짜(MockitoBean). */
class ContentTranslationTest extends IntegrationTest {

    private static final String KEY = "kingsejong-test-admin-key";

    @MockitoBean
    YoutubeClient youtubeClient;

    @MockitoBean
    GeminiClient geminiClient;

    @Autowired
    ContentRepository contentRepository;

    @Autowired
    ContentSeeder contentSeeder;

    @BeforeEach
    void fakes() {
        when(youtubeClient.fetch(anyString())).thenReturn(new YoutubeVideo("pSUydWEqKwE", "NewJeans 'Ditto' Official MV",
                "HYBE LABELS", null, true, 333,
                new YoutubeVideo.Captions("ko", "manual", List.of(
                        new YoutubeVideo.Line(40, 43, "오늘도 너를 기다렸어"),
                        new YoutubeVideo.Line(44, 47, "보고 싶었어 정말로")))));
        when(geminiClient.isEnabled()).thenReturn(true);
        // 가짜 번역: 줄은 "EN:줄", 뜻은 "M:쓸 글"
        when(geminiClient.translate(anyList(), anyList())).thenAnswer(inv -> {
            List<String> lines = inv.getArgument(0);
            List<String> targets = inv.getArgument(1);
            return Optional.of(new GeminiClient.Translation(lines.stream().map(l -> "EN:" + l).toList(),
                    targets.stream().map(t -> "M:" + t).toList()));
        });
    }

    @Test
    void 만들_때_빈_번역과_뜻만_채우고_직접_준_값은_그대로() throws Exception {
        long id = id(importVideo("{\"url\":\"pSUydWEqKwE\",\"mode\":\"kpop\",\"taste\":\"뉴진스\",\"startSec\":39,\"endSec\":48,"
                + "\"lines\":[{\"text\":\"오늘도 너를 기다렸어\",\"startSec\":40,\"endSec\":43,\"translation\":\"I waited again today\"},"
                + "{\"text\":\"보고 싶었어 정말로\",\"startSec\":44,\"endSec\":47}],"
                + "\"tasks\":{\"beginner\":{\"target\":\"오늘\",\"meaning\":\"today\"},\"intermediate\":{\"target\":\"보고 싶었어\",\"meaning\":\"I missed you\"}}}")
                .andExpect(jsonPath("$.lines[0].translation").value("I waited again today"))
                .andExpect(jsonPath("$.lines[1].translation").value("EN:보고 싶었어 정말로"))
                .andExpect(jsonPath("$.tasks.beginner.meaning").value("today"))
                .andExpect(jsonPath("$.tasks.intermediate.meaning").value("I missed you"))
                .andExpect(jsonPath("$.tasks.advanced.meaning").value("M:오늘도 너를 기다렸어"))
                .andExpect(jsonPath("$.seed.tasks[2].meaning").value("M:오늘도 너를 기다렸어")));
        flushAndClear();

        String token = bearer("DGU-0001");
        mockMvc.perform(get("/api/v1/contents/{id}", id).param("stage", "advanced").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.lines[1].translation").value("EN:보고 싶었어 정말로"))
                .andExpect(jsonPath("$.task.meaning").value("M:오늘도 너를 기다렸어"));
        mockMvc.perform(get("/api/v1/contents/{id}", id).param("stage", "intermediate").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.task.meaning").value("I missed you"));
    }

    @Test
    void dryRun도_채운_값을_미리_보여_준다() throws Exception {
        long before = contentRepository.count();
        importVideo("{\"url\":\"pSUydWEqKwE\",\"mode\":\"kpop\",\"taste\":\"뉴진스\",\"dryRun\":true}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lines[0].translation").value("EN:오늘도 너를 기다렸어"))
                .andExpect(jsonPath("$.tasks.beginner.meaning").value(org.hamcrest.Matchers.startsWith("M:")));
        assertThat(contentRepository.count()).isEqualTo(before);
    }

    @Test
    void 다_채워져_있으면_Gemini를_부르지_않는다() throws Exception {
        importVideo("{\"url\":\"pSUydWEqKwE\",\"mode\":\"kpop\",\"taste\":\"뉴진스\",\"startSec\":39,\"endSec\":48,"
                + "\"lines\":[{\"text\":\"오늘도 너를 기다렸어\",\"startSec\":40,\"endSec\":43,\"translation\":\"I waited again today\"}],"
                + "\"tasks\":{\"beginner\":{\"target\":\"오늘\",\"meaning\":\"today\"},\"intermediate\":{\"target\":\"너를 기다렸어\",\"meaning\":\"waited for you\"},"
                + "\"advanced\":{\"target\":\"오늘도 너를 기다렸어\",\"meaning\":\"I waited again today\"}}}")
                .andExpect(status().isCreated());
        verify(geminiClient, never()).translate(anyList(), anyList());
    }

    @Test
    void Gemini가_실패해도_번역_없이_만든다() throws Exception {
        when(geminiClient.translate(anyList(), anyList())).thenReturn(Optional.empty());
        importVideo("{\"url\":\"pSUydWEqKwE\",\"mode\":\"kpop\",\"taste\":\"뉴진스\",\"tasks\":{\"beginner\":{\"target\":\"오늘\",\"meaning\":\"today\"}}}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.contentId").isNumber())
                .andExpect(jsonPath("$.lines[0].translation").isEmpty())
                .andExpect(jsonPath("$.tasks.beginner.meaning").value("today"))
                .andExpect(jsonPath("$.tasks.advanced.meaning").isEmpty());
    }

    @Test
    void 채우기는_관리자_키가_필요하고_Gemini_키가_없으면_503() throws Exception {
        mockMvc.perform(post("/api/v1/admin/contents/translations")).andExpect(status().isUnauthorized());
        when(geminiClient.isEnabled()).thenReturn(false);
        backfill(null)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("TRANSLATION_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("GEMINI_API_KEY")));
        when(geminiClient.isEnabled()).thenReturn(true);
        backfill("{\"limit\":0}").andExpect(status().isUnprocessableEntity());
        backfill("{\"limit\":31}").andExpect(status().isUnprocessableEntity());
    }

    @Test
    void 채우기는_빈_뜻만_채우고_있는_값은_그대로_시드가_다시_돌아도_남는다() throws Exception {
        // 시드 K팝·K드라마 3개: 줄 번역과 초보 뜻은 있고 중수·고수 뜻이 비어 있다
        backfill(null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filled").value(3))
                .andExpect(jsonPath("$.failed").value(0))
                .andExpect(jsonPath("$.contents[?(@.title == '별빛 아래')].filledLines").value(0))
                .andExpect(jsonPath("$.contents[?(@.title == '별빛 아래')].filledMeanings").value(2))
                .andExpect(jsonPath("$.contents[?(@.title == '별빛 아래')].meanings[0].stage").value("intermediate"))
                .andExpect(jsonPath("$.contents[?(@.title == '별빛 아래')].meanings[0].meaning").value("M:별빛 아래"));
        flushAndClear();
        Content starlight = contentRepository.findBySeedKey("kpop-starlight").orElseThrow();
        assertThat(starlight.taskOf(Stage.BEGINNER).orElseThrow().getMeaning()).isEqualTo("sea");
        assertThat(starlight.taskOf(Stage.INTERMEDIATE).orElseThrow().getMeaning()).isEqualTo("M:별빛 아래");
        assertThat(starlight.getLines().get(0).getTranslation()).isEqualTo("Under the starlight above the sea");

        // 다 채웠으니 다시 부르면 대상이 없다
        backfill(null).andExpect(jsonPath("$.contents.length()").value(0));

        // 시드에 뜻이 없으니 채운 값이 남는다
        contentSeeder.run(null);
        flushAndClear();
        assertThat(contentRepository.findBySeedKey("kpop-starlight").orElseThrow()
                .taskOf(Stage.ADVANCED).orElseThrow().getMeaning()).isEqualTo("M:바다 위 별빛 아래");
    }

    @Test
    void overwrite면_있는_값도_새로_만들고_dryRun이면_저장하지_않는다() throws Exception {
        backfill("{\"overwrite\":true,\"dryRun\":true,\"limit\":1}")
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.contents.length()").value(1));
        flushAndClear();
        assertThat(contentRepository.findBySeedKey("kpop-starlight").orElseThrow()
                .taskOf(Stage.BEGINNER).orElseThrow().getMeaning()).isEqualTo("sea");

        backfill("{\"overwrite\":true}")
                .andExpect(jsonPath("$.overwrite").value(true))
                .andExpect(jsonPath("$.contents[?(@.title == '별빛 아래')].filledLines").value(2));
        flushAndClear();
        Content starlight = contentRepository.findBySeedKey("kpop-starlight").orElseThrow();
        assertThat(starlight.taskOf(Stage.BEGINNER).orElseThrow().getMeaning()).isEqualTo("M:바다");
        assertThat(starlight.getLines().get(0).getTranslation()).isEqualTo("EN:바다 위 별빛 아래");
    }

    @Test
    void 채우다_Gemini가_실패하면_failed로_세고_값은_그대로() throws Exception {
        when(geminiClient.translate(anyList(), anyList())).thenReturn(Optional.empty());
        backfill("{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filled").value(0))
                .andExpect(jsonPath("$.failed").value(3))
                .andExpect(jsonPath("$.contents[0].status").value("failed"));
        flushAndClear();
        assertThat(contentRepository.findBySeedKey("kpop-starlight").orElseThrow()
                .taskOf(Stage.INTERMEDIATE).orElseThrow().getMeaning()).isNull();
    }

    @Test
    void afterId로_다음_페이지를_이어서_한다() throws Exception {
        JsonNode first = json(backfill("{\"limit\":1,\"dryRun\":true}")
                .andExpect(jsonPath("$.contents.length()").value(1)));
        long lastId = first.get("lastId").asLong();
        assertThat(first.at("/contents/0/contentId").asLong()).isEqualTo(lastId);

        JsonNode second = json(backfill("{\"limit\":1,\"dryRun\":true,\"afterId\":" + lastId + "}")
                .andExpect(jsonPath("$.contents.length()").value(1)));
        assertThat(second.at("/contents/0/contentId").asLong()).isGreaterThan(lastId);

        // overwrite도 같은 방식
        long last = json(backfill("{\"overwrite\":true,\"dryRun\":true}")).get("lastId").asLong();
        backfill("{\"overwrite\":true,\"dryRun\":true,\"afterId\":" + last + "}")
                .andExpect(jsonPath("$.contents.length()").value(0))
                .andExpect(jsonPath("$.lastId").isEmpty());
    }

    @Test
    void Gemini를_기다리는_사이_값이_들어가면_그_칸은_건너뛰고_실제로_바꾼_칸만_센다() throws Exception {
        when(geminiClient.translate(anyList(), anyList())).thenAnswer(inv -> {
            List<String> lines = inv.getArgument(0);
            List<String> targets = inv.getArgument(1);
            if (targets.contains("보고 싶었어")) {
                // 그 사이 사람이 중수·고수 뜻을 넣음
                Content missed = contentRepository.findBySeedKey("kpop-missed-you").orElseThrow();
                missed.taskOf(Stage.INTERMEDIATE).orElseThrow().fillMeaning("human: I missed you");
                missed.taskOf(Stage.ADVANCED).orElseThrow().fillMeaning("human: I missed you today");
            }
            if (targets.contains("별빛 아래")) {
                // 그 사이 고수 뜻만 들어감
                contentRepository.findBySeedKey("kpop-starlight").orElseThrow()
                        .taskOf(Stage.ADVANCED).orElseThrow().fillMeaning("human: under the starlight");
            }
            return Optional.of(new GeminiClient.Translation(lines.stream().map(l -> "EN:" + l).toList(),
                    targets.stream().map(t -> "M:" + t).toList()));
        });
        backfill(null)
                .andExpect(jsonPath("$.filled").value(2))
                .andExpect(jsonPath("$.skipped").value(1))
                .andExpect(jsonPath("$.contents[?(@.title == '보고 싶었어')].status").value("skipped"))
                .andExpect(jsonPath("$.contents[?(@.title == '보고 싶었어')].filledMeanings").value(0))
                .andExpect(jsonPath("$.contents[?(@.title == '별빛 아래')].status").value("filled"))
                .andExpect(jsonPath("$.contents[?(@.title == '별빛 아래')].filledMeanings").value(1))
                .andExpect(jsonPath("$.contents[?(@.title == '별빛 아래')].meanings[0].stage").value("intermediate"));
        flushAndClear();
        Content missed = contentRepository.findBySeedKey("kpop-missed-you").orElseThrow();
        assertThat(missed.taskOf(Stage.INTERMEDIATE).orElseThrow().getMeaning()).isEqualTo("human: I missed you");
        Content starlight = contentRepository.findBySeedKey("kpop-starlight").orElseThrow();
        assertThat(starlight.taskOf(Stage.ADVANCED).orElseThrow().getMeaning()).isEqualTo("human: under the starlight");
        assertThat(starlight.taskOf(Stage.INTERMEDIATE).orElseThrow().getMeaning()).isEqualTo("M:별빛 아래");
    }

    @Test
    void 시드_쓸_글이_바뀌면_예전_뜻은_버린다() throws Exception {
        // DB의 쓸 글을 시드와 다르게 바꿔 둔다 (시드 파일의 쓸 글이 바뀐 것과 같음)
        contentRepository.findBySeedKey("kpop-starlight").orElseThrow()
                .putTask(Stage.INTERMEDIATE, "별빛", "starlight", null);
        flushAndClear();
        contentSeeder.run(null);
        flushAndClear();
        Content starlight = contentRepository.findBySeedKey("kpop-starlight").orElseThrow();
        assertThat(starlight.taskOf(Stage.INTERMEDIATE).orElseThrow().getTarget()).isEqualTo("별빛 아래");
        assertThat(starlight.taskOf(Stage.INTERMEDIATE).orElseThrow().getMeaning()).isNull();
    }

    private JsonNode json(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private ResultActions backfill(String body) throws Exception {
        var request = post("/api/v1/admin/contents/translations").header("X-Admin-Key", KEY);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(request);
    }

    private long id(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString())
                .get("contentId").asLong();
    }

    private ResultActions importVideo(String body) throws Exception {
        return mockMvc.perform(post("/api/v1/admin/contents/youtube").header("X-Admin-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }
}

package com.kingsejong.domain.content.translate;

import com.kingsejong.domain.content.entity.Content;
import com.kingsejong.domain.content.entity.ContentLine;
import com.kingsejong.domain.content.entity.ContentTask;
import com.kingsejong.domain.content.repository.ContentRepository;
import com.kingsejong.domain.content.translate.dto.TranslationBackfillResponse;
import com.kingsejong.global.common.Mode;
import com.kingsejong.global.common.Stage;
import com.kingsejong.global.error.BusinessException;
import com.kingsejong.global.error.ErrorCode;
import com.kingsejong.infra.gemini.GeminiClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 콘텐츠의 영어 번역(자막 줄)·뜻(난이도별 쓸 글)을 Gemini로 채운다.
 * 비어 있는 값만 채우고 사람이 넣은 값은 건드리지 않는다 (overwrite일 때만 새로 만듦).
 *
 * - 유튜브 콘텐츠 만들기: fill(...)로 저장 전에 채운다 (Gemini가 안 되면 빈 채로 만든다)
 * - 이미 있는 콘텐츠: backfill(...)로 한 콘텐츠씩 차례로 채운다 (Gemini 호출은 트랜잭션 밖, 저장은 콘텐츠마다 짧은 트랜잭션)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ContentTranslator {

    private static final List<Mode> MODES = List.of(Mode.KPOP, Mode.KDRAMA);

    private final GeminiClient geminiClient;
    private final ContentRepository contentRepository;
    private final TransactionTemplate transactionTemplate;

    /**
     * 채운 결과. translations·meanings는 넣은 값에 채운 값을 더한 것 (Gemini가 안 되면 넣은 값 그대로).
     * filledLines·filledMeanings는 이번에 채운 줄 번호(0부터)·난이도. failed = 채울 게 있었는데 Gemini가 답을 못 줌.
     */
    public record Result(List<String> translations, Map<Stage, String> meanings,
                         List<Integer> filledLines, List<Stage> filledMeanings, boolean failed) {

        public boolean filledAny() {
            return !filledLines.isEmpty() || !filledMeanings.isEmpty();
        }
    }

    public boolean isEnabled() {
        return geminiClient.isEnabled();
    }

    /**
     * 자막 줄(lines, 순서대로)과 지금 번역(translations, 같은 순서, null = 없음), 난이도별 쓸 글(targets)과 지금 뜻(meanings).
     * 빈 값이 없으면 Gemini를 부르지 않는다.
     */
    public Result fill(List<String> lines, List<String> translations, Map<Stage, String> targets,
                       Map<Stage, String> meanings, boolean overwrite) {
        List<String> newTranslations = new ArrayList<>(translations);
        Map<Stage, String> newMeanings = new EnumMap<>(Stage.class);
        newMeanings.putAll(meanings);

        List<Integer> lineIndexes = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (overwrite || isBlank(translations.get(i))) {
                lineIndexes.add(i);
            }
        }
        List<Stage> stages = new ArrayList<>(targets.keySet()); // EnumMap이면 난이도 순서
        List<Stage> meaningStages = stages.stream().filter(s -> overwrite || isBlank(meanings.get(s))).toList();
        if (lineIndexes.isEmpty() && meaningStages.isEmpty()) {
            return new Result(newTranslations, newMeanings, List.of(), List.of(), false);
        }

        // 줄은 전부 넣는다 (번역이 있는 줄도 문맥이 됨). 쓸 글도 전부 (뜻이 줄 문맥에 맞게)
        GeminiClient.Translation translated = geminiClient.translate(lines, stages.stream().map(targets::get).toList())
                .orElse(null);
        if (translated == null) {
            return new Result(newTranslations, newMeanings, List.of(), List.of(), true);
        }
        lineIndexes.forEach(i -> newTranslations.set(i, translated.lines().get(i)));
        meaningStages.forEach(s -> newMeanings.put(s, translated.meanings().get(stages.indexOf(s))));
        return new Result(newTranslations, newMeanings, lineIndexes, meaningStages, false);
    }

    /**
     * 보이는 K팝·K드라마 콘텐츠 중 번역·뜻이 빈 것(overwrite면 전부)을 id > afterId부터 limit개까지 차례로 채운다.
     * 응답의 lastId를 다음 호출의 afterId로 넘기면 이어서 한다. Gemini 키가 없으면 아무것도 못 하므로 503.
     */
    public TranslationBackfillResponse backfill(boolean overwrite, int limit, boolean dryRun, Long afterId) {
        if (!isEnabled()) {
            throw new BusinessException(ErrorCode.TRANSLATION_UNAVAILABLE,
                    "Gemini 키(GEMINI_API_KEY)가 서버에 없어서 번역할 수 없어요");
        }
        List<Long> ids = contentRepository.findTranslationTargets(MODES, overwrite, afterId != null ? afterId : 0L,
                PageRequest.of(0, limit));
        List<TranslationBackfillResponse.Item> items = new ArrayList<>();
        int filled = 0;
        int skipped = 0;
        int failed = 0;
        for (Long id : ids) {
            Snapshot snapshot = transactionTemplate.execute(status ->
                    contentRepository.findById(id).map(Snapshot::of).orElse(null));
            if (snapshot == null) {
                continue;
            }
            // Gemini는 트랜잭션 밖에서 (콘텐츠 하나에 최대 수십 초)
            Result translated = fill(snapshot.lines(), snapshot.translations(), snapshot.targets(), snapshot.meanings(), overwrite);
            Result result = translated;
            // 저장하면 실제로 바꾼 칸만 남긴다 (기다리는 사이 바뀐 칸은 빠짐)
            if (!dryRun && translated.filledAny()) {
                result = transactionTemplate.execute(tx -> contentRepository.findById(id)
                        .map(content -> apply(content, snapshot, translated, overwrite))
                        .orElse(new Result(translated.translations(), translated.meanings(), List.of(), List.of(), false)));
            }
            String status;
            if (result.failed()) {
                status = "failed";
                failed++;
            } else if (!result.filledAny()) {
                status = "skipped";
                skipped++;
            } else {
                status = "filled";
                filled++;
            }
            items.add(item(id, snapshot, result, status));
        }
        Long lastId = ids.isEmpty() ? null : ids.get(ids.size() - 1);
        log.info("Translation backfill: {} filled, {} skipped, {} failed (dryRun={}, overwrite={}, lastId={})",
                filled, skipped, failed, dryRun, overwrite, lastId);
        return new TranslationBackfillResponse(dryRun, overwrite, filled, skipped, failed, lastId, items);
    }

    /**
     * 저장. Gemini를 기다리는 사이 콘텐츠가 바뀌었으면(줄·쓸 글이 다르거나 누가 값을 넣음) 그 칸은 건너뛴다.
     * 실제로 바꾼 칸만 담은 결과를 돌려준다.
     */
    private static Result apply(Content content, Snapshot snapshot, Result result, boolean overwrite) {
        List<ContentLine> lines = content.getLines();
        List<Integer> appliedLines = new ArrayList<>();
        for (int i : result.filledLines()) {
            if (i < lines.size() && lines.get(i).getText().equals(snapshot.lines().get(i))
                    && (overwrite || isBlank(lines.get(i).getTranslation()))) {
                lines.get(i).fillTranslation(result.translations().get(i));
                appliedLines.add(i);
            }
        }
        List<Stage> appliedMeanings = new ArrayList<>();
        for (Stage stage : result.filledMeanings()) {
            content.taskOf(stage)
                    .filter(task -> task.getTarget().equals(snapshot.targets().get(stage)))
                    .filter(task -> overwrite || isBlank(task.getMeaning()))
                    .ifPresent(task -> {
                        task.fillMeaning(result.meanings().get(stage));
                        appliedMeanings.add(stage);
                    });
        }
        return new Result(result.translations(), result.meanings(), appliedLines, appliedMeanings, false);
    }

    private static TranslationBackfillResponse.Item item(Long id, Snapshot snapshot, Result result, String status) {
        List<TranslationBackfillResponse.Line> lines = result.filledLines().stream()
                .map(i -> new TranslationBackfillResponse.Line(i, snapshot.lines().get(i), result.translations().get(i)))
                .toList();
        List<TranslationBackfillResponse.Meaning> meanings = result.filledMeanings().stream()
                .map(s -> new TranslationBackfillResponse.Meaning(s, snapshot.targets().get(s), result.meanings().get(s)))
                .toList();
        return new TranslationBackfillResponse.Item(id, snapshot.title(), status, lines.size(), meanings.size(), lines, meanings);
    }

    static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** 트랜잭션 안에서 읽어 둔 콘텐츠 값 (Gemini를 부르는 동안 엔티티를 들고 있지 않으려고). */
    private record Snapshot(String title, List<String> lines, List<String> translations,
                            Map<Stage, String> targets, Map<Stage, String> meanings) {

        static Snapshot of(Content content) {
            Map<Stage, String> targets = new EnumMap<>(Stage.class);
            Map<Stage, String> meanings = new EnumMap<>(Stage.class);
            for (ContentTask task : content.getTasks()) {
                targets.put(task.getStage(), task.getTarget());
                meanings.put(task.getStage(), task.getMeaning());
            }
            List<String> translations = new ArrayList<>();
            content.getLines().forEach(l -> translations.add(l.getTranslation()));
            return new Snapshot(content.getTitle(), content.getLines().stream().map(ContentLine::getText).toList(),
                    translations, targets, meanings);
        }
    }
}

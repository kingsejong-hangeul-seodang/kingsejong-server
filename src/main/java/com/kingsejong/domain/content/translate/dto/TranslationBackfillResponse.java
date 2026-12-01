package com.kingsejong.domain.content.translate.dto;

import com.kingsejong.global.common.Stage;

import java.util.List;

/**
 * 채우기 결과. contents에 콘텐츠마다 채운 값을 그대로 보여 줘서 사람이 확인할 수 있게 한다.
 * lastId = 이번에 본 마지막 콘텐츠 id (없으면 null). 다음 호출의 afterId로 넘기면 이어서 한다.
 * status: filled = 채움(dryRun이면 채울 예정), skipped = 채울 게 없음(기다리는 사이 다른 값이 들어간 경우 포함), failed = Gemini가 답을 못 줌 (다시 부르면 다시 시도).
 */
public record TranslationBackfillResponse(
        boolean dryRun,
        boolean overwrite,
        int filled,
        int skipped,
        int failed,
        Long lastId,
        List<Item> contents
) {

    public record Item(Long contentId, String title, String status, int filledLines, int filledMeanings,
                       List<Line> lines, List<Meaning> meanings) {
    }

    /** index는 0부터 (자막 순서). */
    public record Line(int index, String text, String translation) {
    }

    public record Meaning(Stage stage, String target, String meaning) {
    }
}

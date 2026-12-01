package com.kingsejong.domain.content.translate.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * 비어 있는 영어 번역·뜻 채우기 (관리자). 본문은 빼도 된다.
 * overwrite = true면 이미 있는 값도 새로 만든다 (사람이 넣은 값도 바뀜). limit은 한 번에 처리할 콘텐츠 수 (기본 30).
 * dryRun = true면 저장하지 않고 채울 값만 돌려준다 (Gemini는 부른다).
 */
public record TranslationBackfillRequest(
        Boolean overwrite,
        @Min(1) @Max(100) Integer limit,
        Boolean dryRun
) {

    public static final int DEFAULT_LIMIT = 30;
}

package com.kingsejong.domain.content.translate.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * 비어 있는 영어 번역·뜻 채우기 (관리자). 본문은 빼도 된다.
 * overwrite = true면 이미 있는 값도 새로 만든다 (사람이 넣은 값도 바뀜). limit은 한 번에 처리할 콘텐츠 수 (기본·최대 30, 콘텐츠당 수 초).
 * afterId를 주면 id가 그보다 큰 콘텐츠부터 (앞 응답의 lastId).
 * dryRun = true면 저장하지 않고 채울 값만 돌려준다 (Gemini는 부른다).
 */
public record TranslationBackfillRequest(
        Boolean overwrite,
        @Min(1) @Max(30) Integer limit,
        Boolean dryRun,
        @Min(0) Long afterId
) {

    public static final int DEFAULT_LIMIT = 30;
}

package com.kingsejong.domain.content.youtube;

import com.kingsejong.domain.content.translate.ContentTranslator;
import com.kingsejong.domain.content.translate.dto.TranslationBackfillRequest;
import com.kingsejong.domain.content.translate.dto.TranslationBackfillResponse;
import com.kingsejong.domain.content.youtube.dto.YoutubeImportRequest;
import com.kingsejong.domain.content.youtube.dto.YoutubeImportResponse;
import com.kingsejong.domain.content.youtube.dto.YoutubePreviewRequest;
import com.kingsejong.domain.content.youtube.dto.YoutubePreviewResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 관리자: 유튜브 영상으로 학습 콘텐츠 만들기, 영어 번역·뜻 채우기. 헤더 X-Admin-Key 필요. */
@Tag(name = "Admin", description = "관리자 (X-Admin-Key)")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin")
public class AdminContentController {

    private final YoutubeContentService youtubeContentService;
    private final ContentTranslator contentTranslator;

    @Operation(summary = "유튜브 미리 보기", description = "영상 정보, 한국어 자막 전체, 추천 구간·쓸 글")
    @PostMapping("/youtube/preview")
    public YoutubePreviewResponse preview(@Valid @RequestBody YoutubePreviewRequest request) {
        return youtubeContentService.preview(request.url());
    }

    @Operation(summary = "유튜브로 콘텐츠 만들기",
            description = "url·mode·taste만 넣으면 구간과 쓸 글을 자막에서 추천해 만든다. 같은 영상·시작 초는 덮어쓴다. dryRun이면 저장 안 함")
    @PostMapping("/contents/youtube")
    @ResponseStatus(HttpStatus.CREATED)
    public YoutubeImportResponse importContent(@Valid @RequestBody YoutubeImportRequest request) {
        return youtubeContentService.importContent(request);
    }

    @Operation(summary = "콘텐츠 내리기", description = "목록·다음 글·제출에서 빠진다 (지난 기록은 그대로)")
    @DeleteMapping("/contents/{contentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivate(@PathVariable Long contentId) {
        youtubeContentService.deactivate(contentId);
    }

    @Operation(summary = "영어 번역·뜻 채우기",
            description = "보이는 K팝·K드라마 콘텐츠 중 자막 번역·쓸 글 뜻이 빈 것을 Gemini로 한 콘텐츠씩 채운다. "
                    + "본문은 빼도 된다 (overwrite=false, limit=30, dryRun=false). 응답 lastId를 afterId로 넘기면 이어서. Gemini 키가 없으면 503")
    @PostMapping("/contents/translations")
    public TranslationBackfillResponse backfillTranslations(@Valid @RequestBody(required = false) TranslationBackfillRequest request) {
        TranslationBackfillRequest r = request != null ? request : new TranslationBackfillRequest(null, null, null, null);
        return contentTranslator.backfill(Boolean.TRUE.equals(r.overwrite()),
                r.limit() != null ? r.limit() : TranslationBackfillRequest.DEFAULT_LIMIT,
                Boolean.TRUE.equals(r.dryRun()), r.afterId());
    }
}

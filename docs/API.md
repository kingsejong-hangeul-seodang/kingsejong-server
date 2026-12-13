# API 명세

킹세종 한글서당 서버(프론트엔드 ↔ 백엔드)와 교정 엔진(백엔드 ↔ 교정 엔진)의 API를 정리한다.
서버 API의 주소는 모두 `/api/v1`로 시작한다. 로컬에서는 `http://localhost:8080/swagger-ui.html`에서 Swagger UI로 직접 호출해 볼 수 있다.

## 서버 API

| 구분 | 주소 | 하는 일 |
|---|---|---|
| 인증 | `POST /auth/login` | 로그인 코드로 로그인 |
| 내 정보 | `GET·PATCH /me` | 프로필·레벨·연속 학습 조회, 언어·단계·모드 수정 |
| 콘텐츠 | `GET /contents`, `GET /contents/{id}` | 모드·단계별 목록, 클립·자막·쓸 문장 |
| 취향 | `GET /tastes`, `PUT /me/tastes` | 취향 카드 목록, 고른 취향 저장 |
| 쓰기 | `POST /writings` | 쓰기 제출 → 판정 결과와 경험치·레벨 |
| | `GET /writings`, `GET /writings/{id}` | 쓰기 기록 목록, 기록 하나(결과와 필기 원본) |
| 레벨 테스트 | `GET /level-test`, `POST /level-test/steps/{step}` | 문항 3단계, 단계별 제출 → 통과 여부 |
| 자모 | `GET /jamo`, `GET /jamo/{jamo}` | 자모 도감(40개 숙련도), 자모 상세 |
| 정답 획 | `GET /reference/strokes` | 획순 애니메이션용 정답 획 |
| 관리자 | `POST /admin/youtube/preview`, `POST /admin/contents/youtube`, `DELETE /admin/contents/{id}`, `POST /admin/contents/translations` | 유튜브 클립 미리보기·등록·삭제, 콘텐츠 번역 채우기 (관리자 키 필요) |
| 기타 | `GET /health` | 서버·엔진 상태 확인 |

### 쓰기 제출: `POST /api/v1/writings`

| 구분 | 필드 | 타입 | 설명 |
|---|---|---|---|
| 요청 | `contentId` | int | 쓴 콘텐츠 |
| | `stage` | string | `beginner` / `intermediate` / `advanced` |
| | `canvas` | object | 칸 하나의 크기 `{ w, h }` |
| | `cells[]` | array | 원고지 칸. 칸마다 획 목록, 획마다 점 `[x, y, t, p]` |
| 응답 | `writingId` | int | 저장된 쓰기 기록 번호 |
| | `target` | string | 정답 문장 |
| | `grade` | object | 교정 엔진 판정 응답 그대로 |
| | `reward` | object | 얻은 경험치와 내역, 레벨, 레벨 상승 여부, 연속 학습 일수, 단계 올리기 추천 여부 |
| | `nextContentId` | int | 다음 콘텐츠 |

교정 엔진이 꺼져 있으면 `503 ENGINE_UNAVAILABLE`을 돌려준다.

## 교정 엔진 API

| 주소 | 하는 일 |
|---|---|
| `POST /grade` | 쓴 글을 판정해 글자·띄어쓰기·획순 결과 반환 |
| `GET /reference/{글자}` | 글자의 정답 획(순서·좌표) 반환 |
| `GET /health` | 엔진 상태와 버전 |

### 판정: `POST /grade`

| 구분 | 필드 | 타입 | 설명 |
|---|---|---|---|
| 요청 | `stage` | string | 학습 단계 |
| | `target` | string | 정답 문장 (1~20칸) |
| | `locale` | string | 설명 문장 언어 `ko` / `en` |
| | `sessionId` | string | 서버의 쓰기 기록 번호 |
| | `canvas`, `cells[]` | object, array | 쓰기 제출과 같음 |
| 응답 | `correct` | bool | 글자와 띄어쓰기가 모두 맞음 |
| | `perfect` | bool | 획순까지 모두 맞음 |
| | `cells[]` | array | 칸별 정답·인식 글자, 확신도, 표시(mark), 오류 목록, 획 대응(strokeMap) |
| | `alignment[]` | array | 정답 문장과 쓴 칸의 대응 |
| | `words[]` | array | 어절별 맞음 여부 |
| | `explanations[]` | array | "이렇게 고쳐요" 설명 문장 |
| | `sejong` | object | 킹세종 말풍선 문장과 표정 |

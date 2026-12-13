# kingsejong-server

킹세종 한글서당 백엔드 서버

## 기술 스택

- Java 21, Spring Boot 3.5
- PostgreSQL 16 (Docker), Spring Data JPA
- JUnit 5, Testcontainers
- springdoc (Swagger UI)

## 로컬 실행

### 1. 준비물

- JDK 21 (Gradle은 동봉된 `./gradlew`를 쓰므로 따로 설치하지 않아도 됩니다)
- Docker (로컬 PostgreSQL 16을 띄웁니다)
- 채점까지 해 보려면 Python 3.12 (교정 엔진)

### 2. 서버 실행

```bash
git clone https://github.com/kingsejong-hangeul-seodang/kingsejong-server.git
cd kingsejong-server
docker compose up -d --wait   # PostgreSQL (호스트 포트 5433)
./gradlew bootRun             # 기본 프로필 local, http://localhost:8080
```

- `.env` 없이 기본값으로 뜹니다. DB 포트·비밀번호 등을 바꾸려면 `.env.example`을 `.env`로 복사해 고칩니다.
- 처음 켜면 JPA가 테이블을 만들고, `src/main/resources/seed/`의 개발용 계정·콘텐츠·자모 데이터를 넣습니다.
- 로그인 코드는 `seed/users.json`에 있는 **로컬 개발용** 코드를 씁니다 (local·test 프로필에서만 들어가며, 배포 서버 계정과는 다릅니다).

| 주소 | 설명 |
| --- | --- |
| http://localhost:8080/api/v1 | API |
| http://localhost:8080/api/v1/health | 헬스체크 (DB·엔진 상태) |
| http://localhost:8080/swagger-ui.html | Swagger UI (local에서만 켜짐) |

### 3. 교정 엔진 실행 (쓰기 제출·채점용)

쓰기 제출에는 교정 엔진([Python-correction-engine](https://github.com/kingsejong-hangeul-seodang/Python-correction-engine))이 `localhost:8000`에 떠 있어야 합니다. 엔진이 없어도 로그인·콘텐츠 조회 등 나머지 API는 동작하고, 제출만 503(`ENGINE_UNAVAILABLE`)이 납니다.

```bash
# 엔진 레포에서 (정답 폰트·정답 획 사전 준비는 엔진 README 참고)
python3 -m venv .venv && .venv/bin/pip install -r requirements.txt
.venv/bin/uvicorn app.main:app --port 8000
```

다른 주소면 환경 변수 `ENGINE_BASE_URL`로 바꿉니다.

### 4. 프론트엔드와 함께 실행 (선택)

[kingsejong-frontend](https://github.com/kingsejong-hangeul-seodang/kingsejong-frontend)의 `.env`에 `VITE_API_BASE_URL=http://localhost:8080`을 넣고 `npm ci && npm run dev`로 띄운 뒤 **http://localhost:5173** 으로 엽니다. 서버의 CORS 기본 허용 주소가 `http://localhost:5173`이라, 다른 주소로 열려면 `CORS_ALLOWED_ORIGINS`를 바꿉니다.

### 5. 테스트

```bash
./gradlew test   # Testcontainers가 PostgreSQL을 직접 띄우므로 Docker만 켜져 있으면 됩니다
```

### 선택 환경 변수

| 이름 | 기본값 (local) | 설명 |
| --- | --- | --- |
| `ENGINE_BASE_URL` | `http://localhost:8000` | 교정 엔진 주소 |
| `GEMINI_API_KEY` | 없음 | 콘텐츠 자막 영어 번역·뜻 자동 채우기. 없으면 번역 없이 만듭니다 |
| `JWT_SECRET`, `ADMIN_KEY` | 로컬용 기본값 | 배포(prod)에서는 필수 |

API 명세는 [docs/API.md](docs/API.md), 배포 서버 구성은 [deploy/README.md](deploy/README.md)에 있습니다.

콘텐츠는 `src/main/resources/seed/contents.json`이 원본입니다. 고치고 서버를 다시 켜면 반영되고, DB에서 직접 고친 값은 덮어써집니다.

## 폴더 구조

```
src/main/java/com/kingsejong
├── domain          # 기능별 패키지
│   └── {기능}
│       ├── controller
│       ├── service
│       ├── repository
│       ├── entity
│       └── dto
├── global          # 공통 설정, 인증, 오류 처리, 시드, 헬스체크
└── infra           # 외부 시스템 연동 (교정 엔진)
```

## 협업 컨벤션

| | 형식 | 예 |
| --- | --- | --- |
| 브랜치 | `태그/#이슈번호` | `feat/#12` |
| 커밋 | `태그: 내용` | `Feat: 로그인 API 추가` |
| PR | `이모지 태그 #이슈번호 - 제목` → `dev` | `✨ Feat #12 - 로그인 API` |

태그: `Feat` ✨ · `Fix` 🐛 · `Refactor` ♻️ · `Docs` 📝 · `Chore` 🔧

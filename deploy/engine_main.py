"""배포용 엔진 시작점: 요청을 받기 전에 워커마다 정답 획 사전(68MB)을 미리 읽는다.

미리 읽지 않으면 재시작 직후 채점이 동시에 들어올 때 스레드마다 사전을 따로 읽어
메모리가 치솟고 워커가 죽는다 (OOM). 사전이 아직 없으면 그냥 뜬다.
"""

from app.core import reference
from app.main import app
from app.pipeline import reference_available

if reference_available():
    reference.has_reference("가")

__all__ = ["app"]

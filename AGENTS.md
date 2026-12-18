# 배터리 지킴이 작업 안내

“잠들어도 아침 알람은 울려야 하니까.”라는 고민에서 출발한 사용 흐름을 유지한다.

기술은 Kotlin · Jetpack Compose · Android 접근성 서비스 · 미디어 제어 · AndroidX DataStore · Android Studio · Gradle · JUnit · Google Play Console를 사용한다.

실제 화면만 연결하고 팀 기여와 AI 활용 범위를 구분한다. 개인 정보, 비밀 키, 비공개 링크를 올리지 않는다. 문서 변경 시 기존 실행 절차와 테스트 기록을 보존한다.

## 실행과 확인

Android Studio에서 저장소 루트를 열어 Gradle 동기화 후 실제 기기에서 실행합니다. 테스트 순서는 [기기 검증 안내](TESTING.md)에서 볼 수 있습니다.

Android Studio에서 디버그 빌드 후 `TESTING.md`를 확인한다.

## 사용 안내 관리

README.md의 사용 순서, AI 활용 및 밤 11시부터 아침 7시까지 20%를 남기려면 항목을 실제 동작과 맞춘다. 원본 화면은 공개 developer-portfolio 저장소의 screens 경로를 사용한다.

Google Play 내부 테스트, 기기별 실사용, 자동화 테스트 기록은 각각 검증한 버전과 범위를 명시한다.

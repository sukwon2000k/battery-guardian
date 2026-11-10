# 1.2.0 통합 수정본 검증 상태 (2026-11-09)

## 실제 수행

- GitHub main `8f60024`와 전체 최신 파일을 별도 checkout으로 확인.
- 기존 GitHub Actions run `42193052014`의 로그 확인: SDK 초기화 중 `Failed to find package 'tools'`. Kotlin 컴파일 전 환경 실패.
- Kotlin 16개 파일의 Tree-sitter 구문 분석 및 XML 파싱 검사. 이 검사는 Kotlin 타입 검사나 Android 빌드를 대신하지 않습니다.
- `git diff --check` 검사.
- 이 환경에서 `bash gradlew testDebugUnitTest assembleDebug` 시도: Gradle 다운로드 중 `Network is unreachable`. APK·Gradle 단위 테스트 실행 실패.
- 작업 환경에 adb/emulator와 Android SDK가 없어 Android 에뮬레이터 동작 검증을 수행하지 못함.

- GitHub 직접 반영 시도: create-tree 요청에 403 Resource not accessible by integration. 원격 파일/브랜치 변경 없음, 수정본의 CI 미실행.

## 작성한 테스트

ProtectionEvaluatorTest 5개 + ProtectionPolicyTest 8개 + ProtectionOptionsTest 5개 (보호 로직 18개 + 기본 예제 1개, 전체 19개 테스트 함수). 19:00~07:00 자정 경계, 기준값 포함, OFF/충전/시간 외, 다음 구간, 실패 시 재시도, 최대 3회 제한, 화면 잠김/미디어 오류와 완료 구분, UTC/Seoul의 다른 판정, 24시간 예외, 반복 준비/실행 간격, 보호 동작 7가지 조합 등을 실제 Kotlin 판단기로 시험하도록 작성했습니다.

실제 실행 결과는 GitHub Actions와 사용자의 Android Studio 결과로 별도 확인해야 합니다. 테스트 파일 존재나 구문 검사 통과를 단위 테스트 실행 성공으로 취급하지 않습니다.

## 에뮬레이터 / S22+ — 미검증

[에뮬레이터 테스트 절차](docs/AUTOMATIC_PROTECTION_TEST.md)의 테스트 1~6, 권한 회수·재연결, 실패 후 재시도, 재부팅, 통화·알람, 실제 유튜브 정지, 잠금 상태, 다음 보호 구간 재활성화 모두 기기에서 확인이 필요합니다.

앱이 약 700ms 후 읽은 미디어/잠금 상태는 그 시점의 관측입니다. 장시간 재생 중단·야간 배터리 절감·아침 알람 울림을 보장하는 결과는 아닙니다. 메모리·APK 크기·밤새 배터리 사용량은 측정하지 않았습니다.

버전 1.1.1의 옵션별 에뮬레이터 체크리스트도 docs/AUTOMATIC_PROTECTION_TEST.md에 있습니다. 모든 기기 동작 항목은 미검증입니다. 원형 시계 UI는 제거했습니다.

1.1.1 추가 검사: Keyguard=false/화면 꺼짐=true의 완료 판정, 화면 꺼짐이 미디어·홈 실패를 숨기지 않는지에 대한 Kotlin 테스트를 추가했습니다. 구문 검사만 수행했으며 Gradle 테스트 실행은 다운로드 제한으로 불가합니다. 사용자가 보고한 화면 꺼짐과 코드의 완료 판정 문제를 구분했으며 실제 수정본 재시험은 미완료입니다.

## 1.2.0 추가 검사와 미검증 항목

DeferralFeedbackTest 4개 테스트 함수를 추가했습니다. 전체 테스트 함수는 23개(보호 로직 22개+예제 1개)이며, 실행 성공을 뜻하지 않습니다.

- 같은 보류의 진동 반복 억제, 다른 보류의 5분 간격, 시계 역행, 보류가 완료로 집계되지 않음을 검증하도록 작성.
- 실행 전에 막힌 경우 beginAttempt/complete를 호출하지 않도록 소스 흐름 확인.
- 실행 도중 보류 발생 시 undoAttempt로 이번 시도를 복구하도록 구현. DataStore·기기 통합 검증은 미완료.
- Kotlin 구문·XML 파싱·Manifest의 VIBRATE 권한 및 아이콘 리소스 연결 확인.
- 통화 종료/알람 종료 콜백, 실제 진동, S22+ 설치, 하루 배터리·알람 동작은 미검증.
- SDK/Gradle 다운로드 제한으로 이 작업 환경에서 APK 빌드 불가. 사용자의 PC에서 assembleDebug 실행 필요.

실기 시험은 docs/PHONE_TRIAL.md의 체크리스트를 사용합니다. 플레이 스토어 작업은 현재 범위에서 제외했습니다.

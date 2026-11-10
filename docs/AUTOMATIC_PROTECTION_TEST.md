# 에뮬레이터 자동 보호 검증

이 절차는 사용자의 Windows Android Studio 환경에서 수행해야 합니다. 작성자가 실제 에뮬레이터에서 통과를 확인한 결과가 아닙니다.

## 적용

기존 프로젝트 폴더를 먼저 백업하세요. 이번 전달본은 `main` 커밋 `8f60024`를 바탕으로 수정했습니다. GitHub 연결의 쓰기 권한이 거부되어 원격 브랜치에는 반영하지 못했습니다.

1. 전달한 ZIP을 `C:\AndroidProjects` 같은 영문 경로에 전부 압축 해제합니다.
2. Android Studio **Open**으로 `battery-guardian` 폴더(`settings.gradle.kts`가 있는 곳)를 엽니다.
3. Sync 후 **Medium Phone API 37**을 선택하고 **Run**합니다.
4. 기존 프로젝트에 덮어쓰려면 아래 수정 파일을 복사합니다. Manifest에도 홈 앱 조회용 queries가 추가됐으니 함께 적용하세요. 원래 `local.properties`와 서명 키는 유지하세요. 직접 고친 코드가 있다면 덮어쓰기 전에 비교합니다.

수정 파일: `MainActivity.kt`, `ProtectionService.kt`, `ProtectionEvaluator.kt`, `SettingsRepository.kt`, `GuardianRuntime.kt`, 새 `ProtectionPolicy.kt`, 새 `ProtectionPolicyTest.kt`와 `ProtectionOptionsTest.kt`, `app/build.gradle.kts`, `.github/workflows/android.yml`, 설명 문서. 앱 코드는 `app/src/main/java/com/sukwon/batteryguardian/`, 테스트는 `app/src/test/java/com/sukwon/batteryguardian/` 아래입니다. 디자인 리소스는 기존 그대로입니다.

```powershell
# 프로젝트 최상위에서 Kotlin 단위 테스트 및 APK 생성
.\gradlew.bat testDebugUnitTest assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`. 버전은 1.1.1(코드 4)입니다. 프로젝트 SDK·Gradle·JDK 버전은 기존 그대로입니다. 정상적인 디버그 서명과 달라 설치가 거부되면 오류부터 확인하세요. 앱 삭제는 저장 설정도 지웁니다.

GitHub 반영은 본인 PC에서 수정 파일을 확인한 후 커밋/push하면 됩니다. 이 전달본에 빌드 성공 결과나 APK는 포함하지 않았습니다.

## 실제 기기 입력 먼저 확인

에뮬레이터가 하나만 연결되어 있는 기준입니다. 여러 대면 모든 ADB 명령에 `-s emulator-5554`처럼 정확한 serial을 추가하세요.

```powershell
# Android SDK가 기본 경로에 설치되어 있을 때만 이 경로가 맞습니다.
$adbPath = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adbPath devices
& $adbPath shell date
& $adbPath shell getprop persist.sys.timezone
& $adbPath shell dumpsys battery
& $adbPath shell settings get secure enabled_accessibility_services
& $adbPath shell settings get secure enabled_notification_listeners
```

시각이 한국과 다르면 에뮬레이터 설정의 **System → Date & time**에서 시간대를 Seoul/Asia/Seoul로 맞추거나, 표시된 기기 시각을 포함하는 보호 구간으로 시험하세요. 앱이 PC 시각을 읽는 것은 아닙니다. 시간대는 앱이 몰래 바꾸지 않습니다.

접근성 목록에 `com.sukwon.batteryguardian/.ProtectionService`, 알림 접근 목록에 `com.sukwon.batteryguardian/.MediaAccessService`에 해당하는 컴포넌트가 있는지 확인합니다. Android가 전체 클래스 이름으로 출력할 수도 있습니다. 목록은 권한 설정 확인이며 실제 연결은 앱의 **테스트** 진단에서 별도로 확인합니다. 권한을 ADB로 강제로 켜는 명령은 이 절차에 포함하지 않습니다.

앱 **권한 안내**에서 접근성과 알림 접근을 직접 허용한 뒤 돌아옵니다. 이미 알림 접근은 허용됐으나 연결이 안 된 경우 앱 재진입 시 시스템 재연결을 요청합니다. 계속 연결되지 않으면 설정에서 상태를 확인하세요.

## 재시험 준비 (설정은 보존)

1. 앱의 **테스트 → 자동 보호 재시험 준비**를 누릅니다.
2. 확인창에서 **보호 끄고 이력 초기화**를 선택합니다.
3. 자동 보호가 OFF인지 확인합니다. 시간·잔량·권한은 유지됩니다.
4. 배터리를 100%로 준비합니다.

```powershell
# 충전 연결을 분리한 시뮬레이션부터 적용
& $adbPath shell dumpsys battery unplug
& $adbPath shell dumpsys battery set status 3
& $adbPath shell dumpsys battery set level 100
& $adbPath shell dumpsys battery
```

앱 화면에서 100%, 충전 연결 없음, 실제 기기 시각, 접근성·알림 권한 연결을 확인하세요. 설치 전 버전이 남긴 lastWindow는 성공 여부를 알 수 없어 자동으로 지우지 않습니다. 첫 수정본 테스트에서도 위 재시험 준비가 필요합니다.

## 테스트 1 — 정상 자동 보호

1. **하루 한 번**, 보호 동작 3개 모두 체크 상태로 시작합니다. 보호 시간에 현재 기기 시각이 포함되도록 설정합니다. 기기 시각이 19시 이후라면 **19:00~07:00** 프리셋을 사용합니다.
2. 기준 20%, 자동 보호 ON을 선택합니다. 100%에서는 동작하면 안 됩니다.
3. YouTube에서 영상을 재생하고 Battery Guardian은 화면 밖에 둡니다.
4. 아래 명령을 실행합니다.

```powershell
& $adbPath shell dumpsys battery set level 15
```

기대: 홈 이동, 화면 잠김. Battery Guardian에 돌아오면 `[자동 완료]` 또는 `[자동 실패/부분 실행]`과 실제 판정값이 보여야 합니다. 유튜브의 활성 세션이 없다면 pause 요청은 0건일 수 있습니다. 홈 이동으로만 멈춘 것인지, 세션 제어로 멈춘 것인지 기록과 미디어 정보를 함께 확인합니다.

```powershell
# 별도 터미널에서 실행 전에 열면 차단 이유와 배터리 이벤트를 볼 수 있습니다.
& $adbPath logcat -v time -s BGProtection

# 실행 후 화면 잠금과 미디어 상태 증거 수집
& $adbPath shell dumpsys window policy
& $adbPath shell dumpsys media_session
```

잠금 API의 성공 반환만으로 완료 처리하지 않습니다. 약 700ms 후 실제 디스플레이 꺼짐 또는 Keyguard 잠김과 지원 미디어의 계속 재생 여부를 확인합니다. 이 시점 관측이 이후 영구 정지를 보장하지는 않습니다. 알람·다른 앱 프로세스를 강제 종료하지 않습니다.

## 테스트 2~6

각 음성 조건은 이전 정상 완료 이력과 섞이지 않게 **재시험 준비 → 배터리 100% → 해당 조건 설정**부터 시작합니다.

| 번호 | 조건 | 기대 |
|---|---|---|
| 2 | 현재 시각을 포함하지 않는 시간 구간, 15%, ON | 시간 밖 메시지, 홈 이동·잠금 없음 |
| 3 | 시간 내, 15%, OFF | 자동 보호 OFF, 동작 없음 |
| 4 | 시간 내, 15%, 충전 연결, ON | 충전 연결 메시지, 동작 없음 |
| 5 | 정상 완료 후 같은 날짜에서 100→15% | 추가 잠금 없음, 상세 감시 false |
| 6 | 이력을 지우지 않고 다음 보호 구간으로 기기 날짜/시각 이동 | 새 구간에서 재실행 가능 |

충전 연결은 에뮬레이터의 Extended Controls에서 변경하거나 아래 명령으로 시험합니다.

```powershell
# 충전 상태를 시뮬레이션 (현재 에뮬레이터 지원 여부는 dumpsys로 확인)
& $adbPath shell dumpsys battery set ac 1
& $adbPath shell dumpsys battery set status 2
& $adbPath shell dumpsys battery set level 15
& $adbPath shell dumpsys battery
```

다음 구간 시험은 에뮬레이터 설정에서 자동 날짜/시간을 잠시 끄고 **다음 날짜의 보호 구간**으로 이동합니다. 기존 완료 이력은 지우지 마세요. 시스템 설정을 바꾸고 싶지 않으면 실제 다음 구간에 확인하세요. 날짜 변경은 다른 앱에도 영향을 주므로 시험 후 원래 설정으로 복구합니다.

## 실패·권한·복구 추가 검증

- 접근성 OFF / 알림 접근 OFF / 연결 대기를 각각 구분해 표시하는지 확인.
- 허용된 알림 접근을 회수하면 보호하지 않고 이유를 표시하는지 확인.
- API 실패/재생 지속이면 완료 이력을 남기지 않는지 확인. 실제 실패를 유발하지 못했다면 검증 성공으로 쓰지 마세요.
- 실패 후 최소 60초 대기, 같은 구간 자동 시도 최대 3회. 예약은 비정확 알람이므로 전달이 지연될 수 있습니다.
- 3회 실패 후 상세 감시를 중단하고 사용자 재시험 준비 또는 다음 구간을 기다리는지 확인.
- 앱 화면을 닫아도 접근성 연결이 유지되는지, 재부팅 후 다시 연결되는지 확인.
- 기본 알람과 통화는 별도 테스트. 타사 알람 감지와 아침 알람을 보장한다고 표시하지 않습니다.
- 화면 잠금은 앱 프로세스 종료가 아닙니다. Battery Guardian은 다음 보호를 위해 최소한의 시스템 연결과 예약만 유지합니다.

## 시험 종료 후 복구

```powershell
# 배터리 시뮬레이션 해제
& $adbPath shell dumpsys battery reset
```

변경했다면 에뮬레이터 날짜/시간·시간대도 원래대로 돌립니다. Logcat 화면은 닫아도 됩니다. 민감한 알림 본문을 저장하거나 외부로 전송할 필요는 없습니다.

## 새 선택 기능 추가 시험 — 아직 기기에서 미검증

| 기능 | 준비 | 기대 |
|---|---|---|
| 24시간 | 재시험 준비, 24시간 체크, 시간 범위 밖, ON, 20% 기준, 비충전 15% | 시간과 무관하게 선택 동작 실행 |
| 오전/오후 | 시작=오후 11:00 / 종료=오전 7:00 | 다음 날 오전 7:00 종료 표시 |
| 정오/자정 | 오전 12시, 오후 12시 각각 선택 | 24시간 표기가 00시, 12시로 구분 |
| 하루 한 번 | 완료 후 같은 날짜에 앱 재사용 | 재실행 없음 |
| 필요할 때마다 | 완료 후 앱 재사용/재생, 최소 60초 경과 | 다시 실행, 성공 총횟수 제한 없음 |
| 잠금 반복 방지 | 완료 후 새 사용 없이 대기 | 같은 조건으로 연속 잠금하지 않음 |
| 미디어만 | 홈/잠금 해제, 지원 미디어 재생 | pause만 실행 |
| 홈만 | 미디어/잠금 해제, 알림 접근 OFF | 홈 이동만 실행 |
| 잠금만 | 미디어/홈 해제, 알림 접근 OFF | 잠금만 실행 |
| 조합 | 나머지 4가지 조합도 각각 체크 | 선택한 동작만 수행 |
| 모두 해제 | 마지막 동작 해제 시도 | 마지막 체크는 유지. 전체 중단은 자동 보호 OFF |
| 재시작 | 옵션 변경 후 앱 재실행 | 모든 선택 유지 |

화면을 잠그는 것만으로도 대상 앱 정책에 따라 재생이 멈출 수 있으니 pause 요청 여부와 구분하세요. 홈 이동만 선택했을 때 모든 백그라운드 작업이 중단되는 것은 아닙니다.

## 1.1.1 오판 수정 재시험

1. 기존 프로젝트에 이번 수정본을 적용하고 Sync → Run합니다. 앱 데이터는 삭제할 필요 없습니다.
2. `테스트 → 자동 보호 재시험 준비`로 이전 3회 실패 이력을 초기화합니다. 옵션은 유지됩니다.
3. 비충전 배터리 100% → 자동 보호 ON → YouTube 재생 → 15%로 변경합니다.
4. 화면이 꺼지면 잠시 그대로 두고, 약 1분 뒤 앱을 열어 결과를 확인합니다.
5. `화면 꺼짐 true`이면 Keyguard가 false여도 다른 선택 동작에 오류가 없는 한 `[자동 완료]`가 되어야 합니다.
6. 반복 모드에서는 새 사용 없이 그대로 두었을 때 실패 3회로 누적되지 않는지 확인합니다.
7. 최소 60초 뒤 YouTube를 다시 열어 새 사용에 대한 반복 보호가 되는지 확인합니다.

전체 기기 재시험 결과는 아직 미확인입니다.

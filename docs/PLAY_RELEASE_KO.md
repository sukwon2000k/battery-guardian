# 배포 및 접근성 선언 체크리스트

## 배포 기준

- 패키지: com.sukwon.batteryguardian
- 버전: 1.3.1 / versionCode 12
- 기존 키스토어와 별칭을 유지해 서명합니다. 키 파일·비밀번호는 GitHub에 올리지 않습니다.
- 이미 올린 AAB를 다른 트랙에 사용할 때는 '라이브러리에서 추가'를 사용합니다.
- 코드를 수정해 새 AAB를 업로드할 때는 기존보다 높은 versionCode를 사용합니다.
- 스토어 설명만 바꿀 때는 새 앱 빌드가 필요하지 않습니다.

## 제출 확인

1. 설명·문의 이메일·아이콘·그래픽·실제 스크린샷을 확인합니다.
2. 광고·광고 ID·접근성·데이터 보안 선언을 실제 코드 및 SDK와 일치시킵니다.
3. 접근성은 장애인 지원 전용 도구로 허위 선언하지 않습니다.
4. 앱 내부 접근성 안내에 사용 목적·접근 정보·사용 방식을 설명하고 동의를 받습니다.
5. 선언 영상에 앱 실행, 안내 전체, 거절 후 재진입, 허용, 핵심 동작을 담습니다.
6. 영상은 검토자가 로그인 없이 볼 수 있는지 확인합니다.
7. 게시 개요에서 변경사항 전송 여부를 확인합니다.

이 문서는 승인·게시를 증명하지 않습니다. 최종 상태는 Play Console에서 확인합니다.

## 기기 검증

Android Studio에서 Gradle Sync 후 프로젝트 루트에서 실행합니다.

```powershell
# 단위 테스트 및 디버그 빌드
.\gradlew.bat testDebugUnitTest assembleDebug
```

서명한 release 설치본으로 권한 연결, 미디어 정지, 홈 이동, 잠금, 통화·알람 보류,
충전 중 제외, 반복 실행과 기록을 확인합니다.

## 참고

- https://support.google.com/googleplay/android-developer/answer/9859348?hl=ko
- https://support.google.com/googleplay/android-developer/answer/10964491?hl=ko

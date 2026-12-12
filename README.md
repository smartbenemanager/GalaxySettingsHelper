# 갤럭시 설정 도우미

갤럭시에서 소프트웨어 업데이트, 카메라 셔터음, USB·무선 디버깅을 한 화면에서 관리하는 Android 앱입니다. Android 11(API 30) 이상에서 실행되며 Shizuku의 무선 ADB 코드를 내장합니다.

처음 설치할 때는 최신 릴리스에서 `GalaxySettingsHelper-버전.apk`를 받습니다. [APK 내려받기](https://github.com/smartbenemanager/GalaxySettingsHelper/releases/latest)

## 기능

- **업데이트 제어**는 `com.sec.android.soagent`와 `com.wssyncmldm`을 함께 켜거나 끕니다. 두 패키지를 끄면 수동 업데이트 확인과 다운로드도 제한될 수 있습니다.
- **카메라 무음**은 지원하는 갤럭시에서 셔터음 설정을 바꾸고 변경값을 다시 읽습니다. 적용한 뒤 카메라를 다시 엽니다.
- **USB 디버깅**과 **무선 디버깅**은 초기 권한을 한 번 부여하면 앱에서 각각 켜고 끌 수 있습니다. 무선 디버깅을 켜려면 Wi-Fi에 연결해야 합니다. 무선 디버깅 카드에는 페어링 상태도 표시됩니다.
- **앱 공유하기**는 Android 기본 공유 화면을 엽니다. 일반 공유 대상에는 APK를 제공하고, 설치된 카카오톡이 ZIP 공유를 지원하면 카카오톡에는 ZIP 확장자로 제공합니다. 카카오톡에서 받은 파일을 `.apk`로 바꾸면 설치할 수 있습니다. 두 파일 모두 설치된 APK의 원본 바이트와 서명을 보존합니다.

업데이트와 카메라 설정을 바꾸려면 Wi-Fi 연결과 최초 페어링이 필요합니다. 디버깅 초기 권한이 있으면 앱이 무선 디버깅을 잠시 켜고 작업 후 원래 상태로 돌립니다.

Android에서 기존 페어링 인증을 거절하면 앱에 재페어링 안내가 표시됩니다. 다시 페어링한 뒤 카메라 무음이나 업데이트 제어를 선택합니다.

## 앱 업데이트

앱을 시작하면 GitHub Releases에서 새 버전을 확인합니다. 새 버전이 있으면 버전 번호와 변경 이력이 표시되고, **업데이트** 또는 **나중에**를 선택할 수 있습니다. **앱 업데이트 확인** 버튼으로 다시 확인할 수 있습니다.

**업데이트**를 누르면 APK를 내려받아 파일의 SHA-256, 패키지 ID, 버전과 서명을 검사한 뒤 Android 설치 화면을 엽니다. 이 앱에서 처음 설치할 때는 Android 설정의 **이 출처 허용**을 켜고 돌아온 다음 설치를 확정합니다.

## 무선 디버깅 페어링

1. 휴대전화를 Wi-Fi에 연결합니다. 개발자 옵션이 없으면 **설정 → 휴대전화 정보 → 소프트웨어 정보**에서 **빌드 번호**를 7번 누릅니다.
2. 앱의 **무선 디버깅** 카드에서 **페어링 필요 → 설정 열기**를 누릅니다. 알림 권한을 요청하면 허용합니다.
3. 개발자 옵션에서 **무선 디버깅**을 켜고 **페어링 코드로 기기 페어링**을 선택합니다. 처음 사용하는 네트워크에서는 시스템의 허용 대화상자를 확인합니다.
4. 코드 창을 열어 둔 채 알림창을 내려 **갤럭시 설정 도우미** 알림을 펼칩니다. **6자리 코드 입력**에 시스템이 표시한 숫자를 입력하고 전송합니다.

페어링 포트는 앱이 자동으로 찾습니다. 이후 작업에서 연결 포트 입력창이 나타나면 무선 디버깅 화면의 **IP 주소 및 포트**에 표시된 포트 번호를 입력합니다.

## 디버깅 스위치 초기 권한

페어링한 상태로 무선 디버깅을 켠 뒤 앱에서 **USB 디버깅** 또는 **무선 디버깅** 스위치를 누르고 **권한 설정**을 선택합니다. PC에서 USB ADB로 연결한 경우에는 다음 명령으로도 같은 권한을 부여할 수 있습니다.

```sh
adb shell pm grant --user 0 local.goodlock.updatecontrol android.permission.WRITE_SECURE_SETTINGS
```

다른 Android 사용자 프로필에 설치했다면 `0` 대신 해당 사용자 ID를 지정합니다.

## 새 휴대전화에서 카메라 무음 사용하기

1. Wi-Fi에 연결하고 개발자 옵션에서 **무선 디버깅**을 켠 채 위의 페어링 단계를 완료합니다.
2. 앱에서 **카메라 무음**을 켜고 갤럭시 카메라를 다시 엽니다. 앱은 현재 프로필의 셔터음 설정을 쓰고 다시 읽어 적용 여부를 확인합니다. 셔터음 동작은 모델과 소프트웨어에 따라 다를 수 있습니다. [삼성 카메라 셔터음 안내](https://www.samsung.com/us/support/troubleshoot/TSG10001530/)
3. 무선 디버깅이 꺼져 있을 때도 앱에서 자동으로 준비하려면, 무선 디버깅이 켜져 있을 때 한 번 **권한 설정**을 완료합니다. 이때 부여하는 `WRITE_SECURE_SETTINGS` 권한으로 앱이 작업에 필요한 동안 무선 디버깅을 켜고 이전 상태로 복원합니다.

삼성의 **보안 위험 자동 차단**은 외부 APK 설치와 USB 디버깅 연결에 영향을 줄 수 있습니다. 기기에 차단 안내가 표시되면 삼성 안내에서 적용 범위를 확인합니다. [삼성전자서비스 안내](https://www.samsungsvc.co.kr/solution/1711930)

## 빌드 및 테스트

JDK 17 이상, Android SDK 36, NDK `28.2.13676358`, CMake `3.22.1`이 필요합니다. Android Studio에서 프로젝트를 열거나 `ANDROID_HOME`에 SDK 경로를 설정합니다.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

macOS와 Linux에서는 `./gradlew`를 사용합니다. 생성된 `app/build/outputs/apk/debug/app-debug.apk`는 빌드 환경의 디버그 키로 서명됩니다. 기존 설치에 업데이트하려면 같은 서명 키가 필요합니다.

기기에서 설치 APK와 공유 APK·ZIP의 SHA-256, 파일 읽기 권한과 공유 인텐트 구성을 검사할 수 있습니다. 테스트 앱과 검사 대상 앱을 기기에 설치한 뒤 `ShareChecks`를 실행합니다.

```powershell
.\gradlew.bat :app:installDebug :app:installDebugAndroidTest
adb shell am instrument -w local.goodlock.updatecontrol.test/local.goodlock.updatecontrol.ShareChecks
```

### 릴리스 게시

새 버전을 게시할 때 `app/build.gradle`의 `versionName`과 `versionCode`를 올리고 기존 배포 APK와 같은 키로 서명합니다. `versionName`이 `1.8`이면 `v1.8` 태그로 GitHub 릴리스를 만들고 `GalaxySettingsHelper-1.8.apk`를 첨부합니다. 릴리스 본문에 앱에 표시할 변경 이력을 작성하고, APK를 첨부한 뒤 최신 일반 릴리스로 발행합니다.

## 변경 이력과 오픈 소스 고지

- [버전별 변경 이력](CHANGELOG.md)
- [Shizuku 및 기타 의존성 고지](THIRD_PARTY_NOTICES.md)

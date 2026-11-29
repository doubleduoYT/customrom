# Overuse Controller

디지털 과의존 완화용 시스템 앱 프로토타입이다. 앱을 차단하지 않고, 오래 사용할수록 화면 위에 터치가 통과되는 시각적 방해 효과를 단계적으로 올린다.

- 현재 버전: **0.6.0**
- 대상 ROM: Android 7.1.1 (SDK 25), `/system/priv-app`에 설치

## 동작

- 화면 켠 시간이 누적 10분이 되면 1단계 진입 및 알림
- 이후 2분마다 단계 상승, 최대 5단계
- 화면을 꺼두면 1분마다 단계 하락 (폰이 잠들어 있던 시간과 재부팅 시간도 반영)
- 단계 상승 알림: `단계가 높아졌습니다` / `현재 N단계입니다`
- 단계 하락 알림: `단계가 낮아졌습니다` / `현재 N단계입니다`
- 단계가 높아질수록:
  - 터치가 통과되는 화면 가림 오버레이가 추가됨
  - 화면 색이 차분한 색 사이에서 천천히 바뀜 (빨강 계열·고채도 제외, 번쩍임 없음)
  - 가림 이미지 이동/회전이 저FPS처럼 보여 불편함을 줌
  - 시스템 애니메이션 속도를 늦춰서 동작이 느려진 듯한 느낌을 줌
- 0단계로 돌아오면 오버레이 창을 완전히 제거하고, 애니메이션 속도를 **사용자의 원래 값**으로 되돌림
- **통화 중에는 일시정지**: 오버레이를 숨기고 사용 시간도 세지 않음
- 단계·누적 시간은 저장되므로 앱을 강제 종료하거나 재부팅해도 초기화되지 않음
- 앱이 `persistent`로 선언되어 있어 프로세스가 죽어도 시스템이 다시 띄움
- 오버레이 권한을 꺼도 priv-app 권한으로 스스로 다시 허용함

## 앱 화면

현재 단계, 다음 단계까지 남은 시간, 누적 사용 시간, 권한 상태를 1초마다 보여준다.
단계 테스트 버튼(1/3/5단계, 0단계 리셋)은 **debug 빌드에만** 있다. TWRP 패치에 들어가는 release 빌드에는 없다.

## Android Studio 없이 빌드하기

GitHub `Actions` 탭에서 **Build Overuse Controller Patch** 워크플로를 실행하면 된다 (`app/`, `twrp/` 등이 바뀐 push에서도 자동 실행).

artifact 결과물:

- `app-release.apk`: TWRP 패치에 들어가는 빌드 (테스트 버튼 없음)
- `app-debug.apk`: 테스트 버튼이 있는 빌드
- `overuse-controller-patch.zip`: TWRP 설치용
- `overuse-controller-uninstall.zip`: TWRP 제거용

`v0.6.0`처럼 `v`로 시작하는 태그를 푸시하면 같은 파일이 GitHub Release에도 올라간다.

로컬에서 빌드하려면 (Android SDK 필요):

```bash
./gradlew :app:assembleRelease
./build_patch.sh            # Windows: .\build_patch.ps1
```

## TWRP 적용

1. `overuse-controller-patch.zip`과 `overuse-controller-uninstall.zip`을 둘 다 폰 저장소나 SD 카드에 복사
2. TWRP 진입
3. 가능하면 `System`, `Boot`, `Data` 백업
4. `Install` → `overuse-controller-patch.zip` 선택
5. Swipe to flash
6. Reboot System
7. 부팅 후 앱 아이콘을 한 번 눌러 권한 상태가 모두 정상인지 확인

설치 스크립트는 TWRP의 fstab으로 `/system`을 마운트하므로 기기별 블록 경로를 따로 지정할 필요가 없다. APK 권한(0644)과 SELinux 컨텍스트(`system_file`)도 설정한다.

## 제거

TWRP에서 `overuse-controller-uninstall.zip`을 플래시한다.

- `/system/priv-app/OveruseController` 삭제
- 애니메이션 속도 3종을 기본값 1.0으로 초기화 (`/data`가 암호화되어 TWRP에서 열리지 않으면 건너뜀. 이 경우 개발자 옵션에서 직접 되돌릴 것)

## 주의

- SystemUI.apk 자체를 수정하지 않고 `/system/priv-app`에 시스템 앱을 추가하는 방식이다.
- `WRITE_SECURE_SETTINGS`, `SET_ANIMATION_SCALE`, `UPDATE_APP_OPS_STATS`는 priv-app에 자동으로 주어지는 Android 7 기준 권한이다. Android 8 이상에서는 `privapp-permissions` 화이트리스트 XML이 따로 필요하다.
- 설정 > 앱에서 앱을 **사용 안 함** 처리하는 것까지는 막지 않는다.
- `reference/` 폴더의 `SystemUI.apk`, `framework-res.apk`, `services.jar`, `build.prop`는 대상 ROM에서 뽑은 참고용 파일이고 빌드에는 쓰이지 않는다.

## 변경 이력

### 0.6.0
- TWRP 패치에 `update-binary` 추가: 기존 zip은 TWRP가 설치를 거부할 수 있었음
- `/system` 마운트를 TWRP fstab 기준으로 변경, SELinux 컨텍스트 설정
- 제거용 zip 추가 (앱 삭제 + 애니메이션 속도 초기화)
- 애니메이션 속도 변경이 실제로 적용되도록 수정 (`WRITE_SECURE_SETTINGS`/`SET_ANIMATION_SCALE` 선언, WindowManager로 즉시 적용), 0단계에서 원래 값 복원
- 화면이 꺼져 폰이 잠든 동안 단계가 내려가지 않던 문제 수정
- 0단계에서 오버레이 창 제거 (Android 6/7의 "화면 오버레이 감지됨" 문제 방지)
- 단계/누적 시간 저장: 강제 종료·재부팅으로 초기화되지 않음
- 테스트 버튼을 debug 빌드 전용으로 변경, release 빌드는 테스트 명령 무시
- `android:persistent` 적용, 오버레이 권한 자동 재허용
- 통화 중 일시정지
- 화면 색 변화를 부드럽게 바꾸고 빨강 계열·고채도 제외
- 단계 변경 알림을 밀어서 지울 수 있게 변경, 상태 알림과 채널 분리
- 앱 화면에 현재 단계/남은 시간/권한 상태 표시, 권한 화면이 겹쳐 뜨던 문제 수정
- Gradle wrapper 추가, Windows 패치 스크립트의 zip 경로(`\`) 문제 수정
- 참고용 바이너리를 `reference/`로 이동, 워크플로에서 release 빌드·제거 zip·태그 Release 지원

### 0.2
- WRITE_SETTINGS가 없어도 오버레이/알림이 동작하도록 수정
- 테스트 버튼 추가 (1/3/5단계, 0단계 리셋)

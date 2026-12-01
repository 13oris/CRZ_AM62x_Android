# 검증 결과 · 2026-11-27

사용 환경은 macOS ARM64 호스트와 Android 16 API 36 ARM64 에뮬레이터였다. AVD는 1280×800, 160 dpi, RAM 2 GiB, 4 KiB 페이지로 실행했다.

## 빌드와 앱 동작

| 항목 | 결과 |
|---|---|
| Gradle 빌드 | JDK 17.0.16, SDK 36에서 `assembleDebug`, `testDebugUnitTest`, `lintDebug` 성공 |
| 서명·ABI | APK 서명 v2 검증 성공. `kr.crz.audio` 0.1.0, target 36, `arm64-v8a`. ZIP 16 KiB 정렬 및 LiteRT JNI ELF의 세 LOAD 세그먼트 `0x4000` 정렬 확인 |
| JVM | 8개 통과. 첨부 INI의 7개 섹션 및 쉼표 보존, 잘못된 인덱스·임계값, 지속음 재발행 억제, 재감지와 동시 후보 쿨다운, UTF-8 JSON, 이벤트 이력과 경고 재설정, PCM 프레임 및 WAV 파서 |
| Lint | 오류 0건, 경고 5건. 의존성·Gradle 버전 알림 3건과 가로 방향·ARM64 전용 설정 2건 |
| 화면 | 최종 APK 설치·실행, 예시 경고 열기, 배경 터치 닫기, 자동 해제 4초 설정 적용, 최근 이력 유지 확인. 기본 60초와 새 이벤트의 타이머 재시작은 JVM에서 확인 |
| 마이크 서비스 | Android 16의 foreground type `0x80`과 실행 알림 확인. 홈 이동·복귀, 폰트 크기 변경으로 Activity를 재생성한 뒤에도 동일한 ServiceRecord와 `lastStartId=1` 유지. 앱의 정지 버튼으로 종료 확인 |
| 모델 오류 | 파일 누락 안내와 원본과 다른 클래스 맵 SHA-256 거부를 에뮬레이터에서 확인 |
| USB 미연결 | 모델이 로드된 상태에서 `감지 불가 · USB 마이크 연결 대기`와 비어 있는 점수·레벨 확인 |

[APK](../dist/crz-audio-event-debug.apk) · [JUnit XML](jvm-tests.xml) · [Lint 원문](lint.txt)

APK SHA-256

```
dc697a8b5c2ffea5c2c844f55da705c4e168354d61c55a682483a5942f91f8f5
```

[경고 화면](simulation-alert.png) · [터치 해제 후 평상시 화면](simulation-dashboard.png) · [4초 자동 해제 후 화면](simulation-auto-dismissed.png) · [USB 미연결 화면](usb-unavailable.png)

## 실제 모델 WAV 추론

`tools/demo_wav.py`로 만든 동일한 8초 48 kHz 스테레오 PCM16 입력을 사용했다. SHA-256은 `bc25bac6418a3a60474a3b542c694fb1a4ff90ac8d53f3b1bc6541a77359b479`이다. 원본 두 모델은 검증 중 AVD 앱 전용 폴더로 주입했다. Android LiteRT 1.4.1의 결과를 Linux 원본 C 전처리·프레이밍과 Mac 호스트 LiteRT 2.4.1의 결과에 비교했다. 양쪽 모두 CPU 커널과 3개 스레드를 사용했다.

| 원본 모델 | 입력 프레임 | 1위 일치 | 최대 점수 오차 | 평균 절대 오차 | 최대 dBFS 차이 |
|---|---:|---:|---:|---:|---:|
| `YAMNet.tflite` | 15 | 15/15 | 0.00001069 | 0.000000030612245 | 0.0000005 |
| `YAMNet_Quantized.tflite` | 15 | 14/15 | 0.0625 | 0.00011496321 | 0.0000005 |

두 모델 모두 프레임 수와 샘플 정렬이 일치했으며 프레임마다 521개 점수를 출력했다. 기본 float 모델은 비교 도구의 최대 점수 차이 기준 0.001을 통과했다. 양자화 모델은 기준을 초과했다. 차이의 원인은 확인되지 않았으며, Linux 보드의 최적화 프로필(XNNPACK) 및 TFLite C 2.14.1과의 일치는 별도 검증이 필요하다. 이 WAV는 합성 입력이므로 결과는 실제 소리 감지 정확도 평가가 아니다.

## MQTT 및 Mac 구독

AVD의 TCP 1883을 `adb reverse`로 Mac 루프백의 aMQTT 0.12.2 브로커에 연결했다. `tools/check_mac_subscriber.py`는 첨부 `client.txt`의 실제 MQTT 구독 루프와 `describe()`를 실행하고 팝업·발화 요청의 텍스트를 수집했다.

- 기본 설정에서 예시 경고를 띄웠을 때 수신 0건을 확인했다.
- `simulation_publish = 1`에서 `audio-event`로 PUBLISH 1건이 수신됐다. JSON 6개 필드 자료형, 이벤트 ID 1, UTC Unix 초와 KST 표시, 알림 제목과 발화 문장을 확인했다.
- 브로커로 연결할 수 없는 포트에서 첫 이벤트를 만든 후 연결 경로를 열었다. 다음 이벤트만 ID 2로 수신했고 ID 1은 재전송되지 않았다.
- Mac 팝업 창 렌더링과 실제 `say` 음성은 실행 검증하지 않았다.

[구독 로그](mqtt.txt)

## CRZ 실물에서 남은 검증

CRZ AM625 실물 보드와 USB 마이크는 ADB에서 확인되지 않았다. 보드에서의 PCM 형식·USB 라우팅·실제 녹음, 분리 후 재연결, 기기 LAN을 통한 Mac 구독, 1 GB RAM·512 MiB zram 환경의 장시간 PSS·추론 지연·녹음 누락·저메모리 종료 여부는 미측정이다. 16 KiB 환경은 패키지와 ELF 정렬만 검사했다. 설치에 필요한 산출물은 APK와 별도 모델·설정 파일이며 이번 작업에서 eMMC·SD·부트로더·A/B 슬롯·암호화 설정을 수정하지 않았다.

## CRZ 실물 보드 후속 검증 · 2026-12-01

- Android 16 CRZ AM625에 UART 명령과 이더넷 파일 전송으로 디버그 APK를 설치했다. 보드에서 SHA-256이 위 APK와 일치함을 확인했고 패키지 관리자가 `Success`를 반환했다. 첫 실행의 `am start -W`는 대기 시간 초과를 반환했으나 이후 `topResumedActivity`와 1280×800 화면 캡처에서 앱 실행을 확인했다.
- 시뮬레이션의 Siren 경고와 화면 터치 후 이력 유지가 실물 기기에서 확인됐다. 터치 입력은 Android 셸의 `input tap`으로 주입했다. [보드 경고 화면](crz-board-alert.png) · [경고 해제 후](crz-board-after-dismiss.png)
- 주입한 기본 모델과 클래스 맵을 보드에서 해시 검증했다. 동일 48 kHz 스테레오 PCM16 WAV를 추론해 15개 프레임의 521개 점수를 얻었다. Linux C DSP와 호스트 LiteRT 기준에서 1위 클래스 15/15 일치, 최대 절대 점수 차이 0.00001069, 최대 dBFS 차이 0.0000005였다.
- 커널 ALSA 카드 목록에 `AB13X USB Audio`가 나타났다. 마이크 권한 승인 후 `USB route verified`와 실시간 점수 및 입력 레벨을 확인했다. 앱의 AudioRecord 형식은 48 kHz 스테레오 PCM16, HAL은 48 kHz 모노 PCM16이었다. 한 시점에서 -65 dBFS, 최근 추론 237 ms, 누적 추론 큐 드롭 5건, 녹음 재시작 0건을 관찰했다. 앱 메모리는 `dumpsys meminfo` 기준 PSS 60,697 KiB, RSS 63,084 KiB였다. [실시간 USB 화면](crz-board-usb.png)
- USB 물리 분리·재연결과 장시간 성능은 추가 검증 항목이다. 확인 당시 보드에 TCP 1883 리스너가 없어서 실물 보드에서 Mac으로의 MQTT 알림은 미검증이다.

## 저장소 배포 검증

- 새 프로젝트 경로에서 Gradle APK 빌드, JVM 테스트 8개, Android lint를 다시 실행했다. 함께 배포한 APK는 실물 검증 때 사용한 원본 디버그 APK이며 SHA-256을 확인했다.
- `install_board.py`의 ADB 및 UART·이더넷 모드를 로컬 모의 장치로 실행했다. APK, 모델, 클래스 맵과 INI가 바이트 단위로 일치했고, 올바른 Activity 실행 요청 및 손상된 모델의 설치 전 거부를 확인했다. 실물에서는 위에 기록한 UART·이더넷 전송 절차를 사용했다.

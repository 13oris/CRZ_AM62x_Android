# CRZ AM62x Android 16

TI Processor SDK Android **11.00.01**을 CRZ AM625 GP 보드(1 GiB, BSD101WX1-300 LCD)에 적용합니다.

## 빠른 시작

1. 이 Private 저장소를 clone하고 **Ubuntu 22.04**에서 `./setup.sh`를 실행합니다.
2. [TI 11.00.01 다운로드](https://www.ti.com/tool/download/PROCESSOR-SDK-ANDROID-AM62X/11.00.01)에서 `AM62x_userdebug_11.00.01_emmc.tgz`를 받고 저장소 옆 작업 폴더의 `stock/`에 풉니다. [경로 예제](docs/install.md#1-순정-이미지와-도구-준비)
3. `./build.sh check`로 보드 없이 순정 이미지와 패치 적용을 검사합니다.
4. CRZ용 `panel-simple.ko`와 `pwm_bl.ko`를 작업 폴더의 `inputs/`에 두고 `./build.sh android`를 실행합니다. 팀에서 받은 기준 모듈 2개 또는 기존 CRZ vendor boot 이미지로 준비할 수 있습니다. [모듈 준비와 이미지 재생성](docs/install.md#3-android-이미지-재생성)
5. 실기 확인은 [설치 매뉴얼](docs/install.md#4-보드에서-확인)을 따라 준비합니다. SD 단계에서는 U-Boot를 확인하며 Android는 eMMC에서 부팅합니다.

## 오디오 이벤트 인식 앱

이미 부팅된 CRZ Android 보드에서 USB 마이크 입력, YAMNet 추론과 MQTT 알림을 시험할 수 있습니다. 앱 소스, 디버그 APK, ADB 또는 UART·이더넷 설치기를 별도 폴더에 제공합니다. [앱 설치 및 테스트](apps/audio-event-recognition/README.md)

## 문서

| 목적 | 문서 |
| --- | --- |
| 사용자 빌드·설치 순서 | [설치 매뉴얼](docs/install.md) |
| 포팅 방식과 하드웨어 변경 | [포팅 기록](docs/porting-notes.md) · [변경 목록](docs/change-inventory.md) |
| TI 기준·CRZ 변경·diff | [파일별 보기](docs/review-files.md) |
| 부트로더·모듈을 소스에서 빌드 | [개별 빌드 안내](docs/build-guide.md) |
| 기존 실기 결과와 재생성 결과 | [검증 기록](docs/verification.md) |

기존 CRZ 배포본은 eMMC 냉간 부팅과 LCD·터치 동작을 확인했습니다. 새로 생성한 이미지의 실기 부팅과 빈 eMMC 전체 설치는 미검증입니다.

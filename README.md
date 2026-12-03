# CRZ AM625 Android 16

TI Processor SDK Android **11.00.01**을 CRZ AM625 GP 보드(1 GiB, BSD101WX1-300 LCD)에 적용합니다.

## 처음 설치

[ARM64 설치 매뉴얼](docs/CRZ-AM625-ARM64-소스포팅-매뉴얼.md)의 순서에 따라 TI 원본을 받아 CRZ용으로 패치하고, microSD로 eMMC에 Android를 설치한 뒤 오디오 이벤트 인식 앱을 준비합니다. 매뉴얼은 Mac과 ARM64 Ubuntu를 기준으로 작성했습니다.

| 다운로드 | 내용 |
| --- | --- |
| [Android 설치 키트 ZIP](https://raw.githubusercontent.com/13oris/CRZ_AM62x_Android/main/packages/CRZ-AM625-ARM64-source-kit.zip) · [SHA-256](https://raw.githubusercontent.com/13oris/CRZ_AM62x_Android/main/packages/CRZ-AM625-ARM64-source-kit.zip.sha256) | 최신 매뉴얼, CRZ 패치, SD 설치 도구, APK와 시험용 WAV |
| [MQTT 추가 패키지 ZIP](https://raw.githubusercontent.com/13oris/CRZ_AM62x_Android/main/packages/CRZ-AM625-MQTT.zip) | 보드용 ARM64 브로커와 Mac 수신 클라이언트. [매뉴얼 8.2절](docs/CRZ-AM625-ARM64-소스포팅-매뉴얼.md#L436)에서 설정과 수신 시험을 진행합니다. |

## 개발 및 검증 자료

| 목적 | 문서 |
| --- | --- |
| 저장소에서 U-Boot·커널 모듈·Android 이미지 빌드 | [빌드 안내](docs/build-guide.md) · [개발 환경](docs/environment.md) |
| 기존 보드의 부분 교체와 복구 | [유지보수용 플래싱](docs/flashing-guide.md) · [문제 해결](docs/troubleshooting.md) |
| CRZ 패치와 TI 기준 입력 | [포팅 기록](docs/porting-notes.md) · [변경 목록](docs/change-inventory.md) · [재현 입력](docs/reproduction-inputs.md) · [파일별 diff](docs/review-files.md) |
| 실물 설치 및 재현 검증 | [검증 기록](docs/verification.md) |
| CRZ Audio Events 앱 소스와 개별 테스트 | [앱 문서](apps/audio-event-recognition/README.md) |

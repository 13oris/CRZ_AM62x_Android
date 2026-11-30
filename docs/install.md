# CRZ AM62x Android 설치 매뉴얼

## 준비물

- Private 저장소 접근 권한과 Ubuntu 22.04 Linux 호스트. 아래 명령은 저장소 루트에서 실행합니다.
- TI 11.00.01 **eMMC userdebug** 배포 이미지. 패치 검사는 이 배포본과 셋업 도구만 필요합니다.
- 이미지 재생성 시 CRZ용 패널·PWM 모듈. 기존 CRZ 배포본이 없는 경우 점검을 요청한 담당자에게 기준 모듈 두 파일을 받으세요.
- 실기 점검 시 CRZ AM625 GP 보드, USB UART, 여분 SD 카드, USB fastboot/ADB 연결 및 eMMC 백업.

## 1. 순정 이미지와 도구 준비

[AM62x_userdebug_11.00.01_emmc.tgz](https://dr-download.ti.com/software-development/software-development-kit-sdk/MD-8cVNlmT7Aa/11.00.01/AM62x_userdebug_11.00.01_emmc.tgz)를 내려받습니다. [TI 11.00.01 다운로드와 체크섬](https://www.ti.com/tool/download/PROCESSOR-SDK-ANDROID-AM62X/11.00.01) 사용하는 압축 파일은 TI 페이지의 SHA-256과 비교합니다. 스크립트는 압축 해제된 순정 이미지의 SHA-256도 [고정 manifest](../manifest/ti-11.00.01.json)로 확인합니다.

```sh
./setup.sh
mkdir -p ../CRZ_AM62x_Android-work/{stock,inputs}
tar --strip-components=1 -xf ~/Downloads/AM62x_userdebug_11.00.01_emmc.tgz -C ../CRZ_AM62x_Android-work/stock
```

`stock/` 바로 아래에 `boot.img`와 `super.img`가 있어야 합니다. 예시는 checkout 이름이 `CRZ_AM62x_Android`일 때의 경로입니다. 이름을 바꿨다면 스크립트가 출력한 작업 폴더를 사용합니다.

`setup.sh`가 Ubuntu 패키지, DTC 1.7.2, 이미지 서명·FEC 도구와 AOSP의 공개 개발용 AVB 테스트 키를 준비합니다. 테스트 키의 공개 부분은 이미지 빌드 중 TI 순정 `vbmeta.img`와 대조합니다. 이 키는 TI userdebug 재현용입니다. [AOSP 키 출처](https://android.googlesource.com/platform/external/avb/+/refs/tags/android-16.0.0_r2/test/data/testkey_rsa4096.pem)

## 2. 패치 적용 검사

```sh
./build.sh check
```

`사전 검사 성공`이 나오면 완료입니다. 순정 이미지의 해시와 패치 적용 및 역적용 가능 여부를 확인하며, 보드와 별도 CRZ 모듈 없이 실행할 수 있습니다.

## 3. Android 이미지 재생성

`../CRZ_AM62x_Android-work/inputs/`에 다음 중 하나를 준비합니다.

| 입력 | 준비 방법 |
| --- | --- |
| CRZ 기준 모듈 2개 | 담당자가 제공한 `panel-simple.ko`와 `pwm_bl.ko`를 넣습니다. 둘 다 [기준 모듈 SHA-256](../manifest/ti-11.00.01.json)을 검사합니다. |
| 기존 CRZ vendor boot 이미지 | 기존 배포본의 `vendor_boot_a.img`를 `reference-vendor_boot.img`라는 이름으로 넣습니다. 스크립트가 모듈 두 개를 추출해 각각 기준 SHA-256을 확인합니다. |
| 직접 빌드한 모듈 | [모듈 소스 빌드](build-guide.md#커널-모듈)에서 만든 두 모듈과 해당 SDK ABI의 `Module.symvers`를 넣습니다. 빌드가 기준 import CRC와 일치하는지 확인합니다. |

모듈 ZIP을 받았다면 저장소 루트에서 풀 수 있습니다.

```sh
python3 -m zipfile -e ~/Downloads/CRZ_AM62x_Android-module-inputs.zip ../CRZ_AM62x_Android-work/inputs
```

TI 순정 `super.img`에 있는 `edt-ft5x06.ko`, `zram.ko`, `zsmalloc.ko`는 자동으로 추출하고 해시를 확인합니다. 같은 이름의 TI 순정 패널 모듈은 CRZ LCD용 변경을 포함하지 않습니다.

```sh
./build.sh android
```

완료되면 작업 폴더의 `android/`에 슬롯 A 이미지 6개와 `SHA256SUMS`, `build-report.json`이 생깁니다. ext4, SELinux 정책, AVB 검증과 최종 이미지 해시 검사가 통과해야 완료입니다. 기존 출력 폴더는 보존되므로 다시 빌드할 때는 해당 폴더를 먼저 다른 이름으로 옮깁니다.

## 4. 보드에서 확인

1. [SD 부트로더](flashing-guide.md#sd-부트로더)의 CRZ GP용 U-Boot 3개를 준비합니다. 기존 배포 파일을 사용하거나 [부트로더를 빌드](build-guide.md#u-boot)합니다. SD로 U-Boot가 시작되는지 UART 115200 8N1에서 확인합니다.
2. eMMC를 백업하고, eMMC의 부트로더가 CRZ GP용이고 Android가 [같은 TI 기반 이미지](flashing-guide.md#이미-ti-기반-이미지가-있는-보드)인지 확인합니다. SD에서 U-Boot를 시작한 것만으로 eMMC 부트로더가 설치되지는 않습니다. eMMC 부트로더가 다르면 [boot0 절차](flashing-guide.md#emmc-boot0)와 보드 백업부터 확인합니다. 같은 묶음의 `vendor_boot_a`, `vendor_a`, `vbmeta_a`를 사용합니다. 플래싱은 기본 사전 검사 후 각 대상에 대해 명시적으로 승인합니다. [빈 eMMC 절차](flashing-guide.md#빈-emmc의-ti-기반-설치)는 미검증입니다.
3. SD를 빼고 eMMC로 부팅합니다. UART·ADB에서 Android 16 및 `sys.boot_completed=1`을 확인한 뒤 LCD·터치를 확인합니다. 새로 생성한 이미지의 실기 부팅 결과는 별도의 검증 기록으로 남깁니다. [검증 항목](flashing-guide.md#부팅과-주변장치-검증)

오류가 나면 [문제 해결](troubleshooting.md)을 참고하세요.

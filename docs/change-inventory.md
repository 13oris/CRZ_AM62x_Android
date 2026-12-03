# 배포 변경 목록

기준은 TI AM62x Android 11.00.01 eMMC userdebug 배포본이며, 비교 대상은 2026-11-24 보드 읽기 해시와 일치하는 CRZ 릴리스입니다.

| 적용 위치 | 변경 |
| --- | --- |
| U-Boot `arch/arm/dts/Makefile` | 수정. CRZ R5 DTB를 빌드 목록에 등록합니다. |
| U-Boot `arch/arm/dts/k3-am62-crz-common-u-boot.dtsi`, `k3-am625-crz-binman.dtsi`, `k3-am625-crz-u-boot.dtsi`, `k3-am625-r5-crz.dts` | 추가. CRZ 공통·R5·A53 설정과 부트 이미지 구성입니다. |
| U-Boot `dts/upstream/src/arm64/ti/k3-am625-crz.dts` | 추가. CRZ A53 보드 DT입니다. |
| U-Boot `configs/am62x_evm_a53_defconfig`, `configs/am62x_evm_r5_defconfig` | 수정. CRZ DT를 선택합니다. |
| U-Boot `boot/bootmeth_android.c`, `boot/image-android.c`, `cmd/abootimg.c`, `include/image.h` | 수정. `init_boot` 주소 전달, 인자 중복 처리, ramdisk와 bootconfig 처리를 반영합니다. |
| U-Boot `include/env/ti/android.env` | 수정. 1 GiB 보드의 `vendor_boot`, `init_boot`, DT overlay 로드 주소를 설정합니다. |
| 커널 `drivers/gpu/drm/panel/panel-simple.c` | 수정. BSD101WX1-300 DPI 패널의 1280×800 타이밍을 추가합니다. |
| `vendor_boot_a` DTB 테이블 0번 | 수정. CRZ 보드 DT, LCD enable·PWM·밝기 보간, EDT 터치 17 ms 폴링을 담습니다. |
| `vendor_boot_a` 헤더의 커널 cmdline | 수정. CMA 512 MiB→128 MiB, `quiet` 제거, UART 진단 로그 설정을 반영합니다. |
| `vendor_boot_a` ramdisk | `lib/modules/`에 `edt-ft5x06.ko`, `panel-simple.ko`, `pwm_bl.ko`, `zram.ko`, `zsmalloc.ko`를 추가합니다. `modules.load`와 `modules.dep`를 수정합니다. |
| `vendor_a`의 `etc/ueventd.rc`, `etc/selinux/vendor_sepolicy.cil`, `etc/selinux/precompiled_sepolicy` | 수정. 백라이트 권한과 sysfs 라벨을 부여합니다. `precompiled_sepolicy`는 재컴파일 산출물입니다. |
| `vendor_a`의 `etc/audio_policy_configuration.xml`, `etc/usb_audio_policy_configuration.xml` | 수정. 무음 출력 경로를 만들고 USB 입력의 고정 44.1 kHz 프로파일을 제거합니다. |
| `vendor_a`의 `etc/vintf/manifest/crz-audio-stub.xml` | 추가. Audio HAL stub을 선언합니다. |
| `vendor_a`의 `etc/fstab.am62.mmc`, `etc/fstab.am62.mmc.avb` | 수정. zram을 300 MiB에서 512 MiB로 확대합니다. |
| `vbmeta_a` | 수정. 변경된 vendor와 vendor boot의 AVB 정보를 반영합니다. |
| eMMC `boot0` | 수정. 검증된 `tiboot3.bin`, `tispl.bin`, `u-boot.img` 구성으로 재구성했습니다. |

## 검증

- U-Boot 13개 파일을 포함한 패치, 패널 패치, DTB 패치, vendor boot 헤더·ramdisk 목록 패치와 vendor 텍스트 패치를 각각 기준 파일에 적용했습니다. 적용 후 내용을 비교하고 역적용 사전 검사도 통과했습니다. U-Boot 패치는 원본 작업본의 공백까지 보존합니다.
- DTC 1.7.2로 첫 번째 배포 DTB를 바이트 단위로 재생성했습니다. `boot_a`, `init_boot_a`, `dtbo_a`는 TI 순정 파일과 바이트가 같습니다.
- 과거 보드 읽기 결과에서 SD 없는 eMMC 부팅, 1280×800 LCD, 터치·스크롤, SELinux Enforcing, FBE, 512 MiB zram, 오디오 정책 초기화를 확인했습니다.
- Ubuntu VM에서 모듈 컴파일과 ABI 확인, 6개 Android 이미지 재생성과 ext4·AVB 확인을 완료했습니다. GNU 교차 도구로 TI 전체 U-Boot 체인도 빌드했습니다. TI 기본 x86_64 도구 경로와 신규 산출물의 실기 부팅은 미검증입니다. [검증 결과](verification.md)
- 이후 2026-12-02에 같은 실물 보드에서 설치 SD로 eMMC를 재설치하고 냉간 부팅했습니다. USB 마이크 녹음, 터치 IRQ·deep suspend와 장기 안정성은 별도 검증 항목입니다. 재부팅 뒤 홈 아이콘이 간헐적으로 비는 현상이 남아 있습니다. WM8960은 보드 시험에서 I2C 초기화에 실패했습니다.

# 固件库

所有固件平铺在本目录，不再按车型分子文件夹。

| 文件 | 车型 | 槽位 |
|---|---|---|
| dz110p_dis.bin | DZ 110P | DIS（0x01） |
| dz110pmk2.仪表控制器.V1.6.3.BIN | DZ 110p MK2 | TFT（0x23） |
| F2Z110MAX_DIS_2401.bin | F2z 110 MAX | DIS（0x01） |
| F2Z110MAX_TFT.bin | F2z 110 MAX | TFT（0x23） |
| FZMIX_2025_DIS_0D07_未解速.bin | FzMIX 2025 | DIS（0x01） |
| FZMIX_2025_DIS_0D07_解25.bin | FzMIX 2025 | DIS（0x01） |
| FZMIX_2025_TFT_0155.bin | FzMIX 2025 | TFT（0x23） |
| f90m.仪表控制器.V2.5.11.BIN | F90 M & FZ MIX | TFT（0x23） |
| f90m.电机控制器.V6.4.5.BIN | F90 M & FZ MIX | DIS（0x01） |
| MMax110MK2.bin | MMAX110MK2 | DIS（0x01） |
| MZ MAX_.bin | MZ MAX | DIS（0x01） |
| mzmax.彩屏仪表.V2.5.15.BIN | MZ MAX | TFT（0x23） |
| mzmix.彩屏仪表.V1.5.6.BIN | MZ MIX | TFT（0x23） |
| mzmix.电机控制器.V2.6.6.BIN | MZ MIX | DIS（0x01） |
| mzmix.铅酸计量板.V2.8.7.BIN | MZ MIX | 计量板，不属于上述两个槽位 |
| n370c.仪表控制器.V1.5.1.BIN | N3 70C | TFT（0x23） |
| N385C_DIS_0151.bin | N3 85C | DIS（0x01），NinebotTea 加密容器（可正常载入） |
| N385C_DIS_0151_decrypted.bin | N3 85C | DIS（0x01），已解密明文（RAW N2VC1），仅供分析 |
| nzmix.仪表控制器.V1.3.14.bin | NZ MIX | TFT（0x23） |
| nzmix.铅酸计量板.V2.8.6.BIN | NZ MIX | 计量板，不属于上述两个槽位 |

来源：用户自行收集，仅作个人刷写备份用。

用法：App 的「固件下载」页只拉上游 EVWD1337 的在线清单，这里的文件需要自行拷进手机后，用首页「自定义固件 → 选择文件」挑本地 `.bin`。

风险：固件必须与车型、硬件版本严格对应。写错会让仪表或控制器无法启动，需要返厂处理。作者不对后果负责。

# LobbyToys · 哈基米钢琴资源包

配合 `LobbyToys 1.11.0+` 使用：坐在登记的钢琴楼梯上，右键第 9 格钢琴菜单，切到 **「哈基米」**。
之后每弹一个音，插件用**一阶字符马尔科夫链**从 15 个音节里抽取下一个音节，
再播放该音节对应 **MIDI 47–96** 的预渲染样本（`pitch=1.0`，不再由客户端变调）。

## 音节

```text
哈 基 米 摸 南 北 绿 豆 阿 西 噶 呀 库 那 路
```

每个音节有 50 个半音样本，sound id 形如：

```text
lobbytoys:hachimi_ha_47 ... lobbytoys:hachimi_ha_96
lobbytoys:hachimi_lu_47 ... lobbytoys:hachimi_lu_96
```

转移概率表来自 hachimi-automaton 的 `models/character_markov/哈基米.json`，
已内嵌在插件 jar 的 `hachimi-markov.json` 里；资源包只负责音频。

## 内容（`pack/` 目录）

```text
pack/
  pack.mcmeta                         # min_format: 88, max_format: 88
  assets/lobbytoys/sounds.json
  assets/lobbytoys/sounds/hachimi/    # 15 个音节 × 50 个半音（MIDI 47..96）= 750 个 OGG
    ha_47.ogg ... ha_96.ogg
    ...
    lu_47.ogg ... lu_96.ogg
```

## 直接使用

1. 将 `pack/` 目录打包为 ZIP（注意 ZIP 内路径必须是正斜杠 `assets/lobbytoys/...`，归档产物不入库）并上传到玩家可访问的 HTTP(S) 地址；
2. 在服务端 `server.properties` 配置：

```properties
resource-pack=https://forum.gtmc.top/uploads/short-url/ihn9r3L5ZiVxAsoF7pwCT5papK5.zip
resource-pack-sha1=801de379dcd7ae908925d8d6d66201d10063c9ed
require-resource-pack=true
```

> 1.11.3 包约 **5.3MB**：15 个音节 × 50 个半音，共 750 个 OGG；
> 稳定段 + 0.30 秒统一时长 + `afftdn` 降噪 + Rubber Band R3 保共振峰；
> 插件再按每音节 < ±1.5% 微调 C4 实测偏差。

> 26.2 的 `pack.mcmeta` 不能用旧的单独 `pack_format`，必须写
> `min_format: 88` / `max_format: 88`；否则客户端报
> `Pack declares support for version newer than 64, but is missing mandatory fields min_format and max_format`，
> 整包 sounds 被忽略，Hachimi 会显示 `unknown soundEvent`。
>
> ZIP 内路径必须是 `assets/lobbytoys/...` 正斜杠；Windows 的 `Compress-Archive`
> 可能写成 `assets\lobbytoys\...`，Minecraft 同样读不到 `sounds.json`。
>
> `sounds.json` 的 `name` 必须带命名空间：`lobbytoys:hachimi/ha`；只写 `hachimi/ha`
> 会去 `minecraft:sounds/hachimi/ha.ogg` 找，日志报 `File ... does not exist`。

3. 重启服务端，玩家接受资源包后即可听到哈基米音色。

`require-resource-pack=true` 会强制玩家下载；如果只是可选资源包，可改成 `false`，没装的玩家仍能玩，
只是哈基米音节静音，原版音色不受影响。

## 替换采样

每个音节每个半音一个 OGG，按拼音 + MIDI 放在：

```text
pack/assets/lobbytoys/sounds/hachimi/<pinyin>_<midi>.ogg
```

| 音节 | 文件前缀 | sound id 前缀 |
| --- | --- | --- |
| 哈 | `ha_47.ogg` … `ha_96.ogg` | `hachimi_ha_` |
| 基 | `ji_47.ogg` … `ji_96.ogg` | `hachimi_ji_` |
| 米 | `mi_47.ogg` … `mi_96.ogg` | `hachimi_mi_` |
| 摸 | `mo_47.ogg` … `mo_96.ogg` | `hachimi_mo_` |
| 南 | `nan_47.ogg` … `nan_96.ogg` | `hachimi_nan_` |
| 北 | `bei_47.ogg` … `bei_96.ogg` | `hachimi_bei_` |
| 绿 | `lv_47.ogg` … `lv_96.ogg` | `hachimi_lv_` |
| 豆 | `dou_47.ogg` … `dou_96.ogg` | `hachimi_dou_` |
| 阿 | `a_47.ogg` … `a_96.ogg` | `hachimi_a_` |
| 西 | `xi_47.ogg` … `xi_96.ogg` | `hachimi_xi_` |
| 噶 | `ga_47.ogg` … `ga_96.ogg` | `hachimi_ga_` |
| 呀 | `ya_47.ogg` … `ya_96.ogg` | `hachimi_ya_` |
| 库 | `ku_47.ogg` … `ku_96.ogg` | `hachimi_ku_` |
| 那 | `na_47.ogg` … `na_96.ogg` | `hachimi_na_` |
| 路 | `lu_47.ogg` … `lu_96.ogg` | `hachimi_lu_` |

替换后重新打包，**必须用 Python `zipfile` 保证正斜杠**（Windows `Compress-Archive` 会写反斜杠）：

```powershell
python -c "import os,zipfile; p=r'.\pack'; z=zipfile.ZipFile(r'.\LobbyToys-Hachimi.zip','w',zipfile.ZIP_DEFLATED); [z.write(os.path.join(r,f),os.path.relpath(os.path.join(r,f),p).replace(os.sep,'/')) for r,d,fs in os.walk(p) for f in fs]; z.close()"
(Get-FileHash .\LobbyToys-Hachimi.zip -Algorithm SHA1).Hash.ToLower()
```

## 说明

- 采样来自 [hachimi-automaton](https://github.com/connoryyan/hachimi-automaton) 的 `assets/samples/`；
  用 Rubber Band `-F` 保共振峰变调到 MIDI 47–96，单声道、0.5 秒以内截断、峰值归一化。
  原项目 MIT 协议，人声采样请确认分发权限。
- `pack.mcmeta` 必须写 `min_format: 88` / `max_format: 88`（26.2 资源包格式 88）；
  只写 `pack_format` 会报 `missing mandatory fields min_format and max_format`。
- `sounds.json` 的 `name` 必须带 `lobbytoys:` 命名空间，例如 `lobbytoys:hachimi/ha_60`。
- 只需要资源包，**不需要数据包**；插件用 `Player#playSound(Location, String, ...)` 直接发自定义 sound event。
- 如果客户端没有加载资源包，`lobbytoys:hachimi_*` 会静音，不会报错。
- 想加更多音节，需要同时改资源包、`HachimiLyrics.PINYIN` 和 `hachimi-markov.json` 的转移表。


# 歌词字体包 / Lyric fonts

`app/src/main/assets/fonts/` 里的每个字体都是开源字体（SIL Open Font License 1.1，允许商用），
并被裁剪到同一套字符集，以控制 APK 体积。

## 清单

| 文件 | 字体 | 上游仓库 | 许可 | 原始大小 | 子集大小 |
|---|---|---|---|---|---|
| `wenkai.ttf` | 霞鹜文楷 Lite | `lxgw/LxgwWenKai` | OFL 1.1 | 13.3 MB | 1.73 MB |
| `zhuque.ttf` | 朱雀仿宋 | `TrionesType/zhuque` v0.212 | OFL 1.1 | 8.42 MB | 2.28 MB |
| `smile.ttf` | 得意黑 | `atelier-anchor/smiley-sans` v2.0.1 | OFL 1.1 | 2.51 MB | 0.95 MB |
| `notosans.ttf` | 思源黑体 SC | `googlefonts/noto-cjk`（SubsetOTF/SC） | OFL 1.1 | 8.33 MB | 0.91 MB |
| `notoserif.ttf` | 思源宋体 SC | `googlefonts/noto-cjk`（SubsetOTF/SC） | OFL 1.1 | 11.63 MB | 1.29 MB |
| `pixel.ttf` | 方舟像素 12px 比例 zh-Hans | `TakWolf/ark-pixel-font` 2026.11.10 | OFL 1.1 | 5.07 MB | 0.68 MB |

合计约 **7.9 MB**（原为 1.73 MB）。字体增删只需改 `FontManager.ALL` 一行 + 放入/删除文件，
缺失的字体不会出现在选择器里（`FontManager.faces()` 会按 `assets/fonts` 实际内容过滤）。

## 字符集（与原有 WenKai 子集一致）

- ASCII `U+0020–U+007E`
- GB2312 一级汉字 3755 字（`0xB0A1–0xD7F9`）
- 中文标点与常用符号（`、。，．·；：？！…—～《》「」【】（）""''` 等）
- 全角字符 `U+FF01–U+FF5E`

共 **3970 个字符**。更冷僻的字没有裁剪进来，由 Android 的字体回退链用系统字体补上，
不会出现方块。

## 子集化命令

需要 `fonttools`（`python -m pip install fonttools`）：

```bash
python -m fontTools.subset 源字体.ttf \
  --text-file=charset.txt \
  --output-file=目标.ttf \
  --layout-features=kern \
  --name-IDs='*' --name-languages='*' \
  --drop-tables+=DSIG
```

`charset.txt` 的生成方式：

```python
chars = set(chr(c) for c in range(0x20, 0x7F))
for hi in range(0xB0, 0xD8):
    for lo in range(0xA1, 0xFF):
        try:
            chars.add(bytes([hi, lo]).decode('gb2312'))
        except Exception:
            pass
chars.update('　、。，．·；：？！…—～《》〈〉「」『』【】〔〕（）［］｛｝“”‘’％＋－×÷＝℃°')
chars.update(chr(c) for c in range(0xFF01, 0xFF5F))
open('charset.txt', 'w', encoding='utf-8').write(''.join(sorted(chars)))
```

## 许可注意

OFL 1.1 允许随应用分发与商用，但要求：

1. 保留字体的版权声明与许可文本（随应用一起提供，本文件即记录）；
2. 不得单独售卖字体本身；
3. 若修改字形并以新名称发布，需避免使用原保留字体名（Reserved Font Name）。

如果后续要上架应用商店，建议在「关于」页附上上述来源与 OFL 说明；
仓库内保留本文件即可满足"随附许可"的最低要求。

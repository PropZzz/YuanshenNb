# V1 视觉参考字体

这些字体以保留全部字形的 WOFF2 格式复用于仓库 `main:web/stitch/assets/fonts/`，与 V1 的字体声明一致。没有迁入旧版脚本或页面。

| 文件 | 参考字体声明 |
| --- | --- |
| bad5f68b18b9.woff2 | Inter 400 |
| 11e1d80f42f9.woff2 | Inter 500 |
| e9191f0db3ed.woff2 | Inter 600 |
| 1be3d765b0bd.woff2 | Inter 700 |
| 12116428bc46.woff2 | Noto Serif 600 |
| 9a7592e4e65a.woff2 | Noto Serif 700 |

`main-reference.css` 来源为同目录下的 `12238e2340c3.css`。字体以 `font-display: swap` 加载；中文继续使用设计令牌声明的本地字体后备。

未被运行时代码引用的 Material Symbols 字体已删除。`src/components/ui/reference-icons.tsx` 的 SVG 路径从同一字体抽取，保持旧组件的尺寸和无障碍接口，同时匹配原版图标轮廓；不是另一套图标的近似替代。来源为 main 分支保留的 Google Material Symbols 字体资源。

2026-11-30：六个正文/标题字体从 2,193,792 字节压缩至 765,212 字节；连同移除 971,312 字节孤儿图标字体，字体总体积减少 75.82%。保留全部字形、原字重与 font-display: swap；未对子集裁切。

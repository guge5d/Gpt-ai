# H5 UI Kit

一个无框架依赖的 HTML / H5 元素与 UI 组件库。一个组件可切换四套视觉体系：**Material / Liquid Glass / Flat / Depth**。

## 视觉体系
- **Material**：层级明确、表面与投影、清晰的交互反馈。
- **Liquid Glass**：半透明材质、背景模糊、高光与折射感（渐进增强）。
- **Flat**：低装饰、低阴影、强调信息与色彩。
- **Depth**：渐变表面、内外阴影、按压凹陷与空间层次。

通过 `data-style="material|liquid|flat|depth"` 在页面或局部容器切换。支持亮/暗主题及统一圆角、颜色、间距、阴影、模糊和动效 Token。

## 按钮七种状态
所有可操作按钮和 action 控件统一提供七种反馈：
1. **Hover** 悬停：指针移入。
2. **Focus** 聚焦：键盘导航与 `:focus-visible`。
3. **Pressed** 按下：`:active` 与瞬时缩放。
4. **Held** 按住：Pointer Events 追踪持续按压，`data-ui-state="held"`。
5. **Released** 松开：释放后短暂显示 `data-ui-state="released"`，再自动复位。
6. **Disabled** 禁用：`:disabled` 或 `aria-disabled="true"`。
7. **Loading** 加载中：`data-loading="true"` 或 `aria-busy="true"`，显示 spinner 并阻止重复点击。

四种风格都分别定义状态反馈。触屏与鼠标共用 Pointer Events；键盘聚焦保留可见焦点环。

## 覆盖范围
- 原生 HTML：标题、段落、链接、列表、引用、代码、表格、表单、按钮、媒体、图形、语义标签、details/summary、dialog 等。
- 基础组件：卡片、徽标、头像、进度条、骨架屏、导航、菜单、开关、Tooltip。
- 浮层与反馈：Dialog、Modal、Alert Dialog、Confirm、左右 Sidebar、Drawer、Popover、Tooltip、Toast/通知、Banner、Bottom Sheet。
- 扩展组件：Alert、Chip、Tabs、Accordion、Pagination、Breadcrumbs、Stepper、Stat、Empty State、Meter、Field、Command、Rating。
- 特殊视觉：Glass、Glow、Tilt/Depth、Shimmer、渐变与阴影。\n- 动画系统：fade-in、fade-up、scale-in、slide-left/right、pulse、shake、float；支持滚动显现、CSS 动效类与 prefers-reduced-motion。\n- 浮层系统提供焦点约束、Esc 关闭、遮罩关闭、焦点恢复与背景滚动锁定。

## WHATWG 标准元素实验室

- 标准元素目录：**115 个**，按 WHATWG HTML Living Standard 第 4 章分类。
- `h1` 至 `h6` 按六个独立元素统计；SVG `svg` 与 MathML `math` 作为 HTML 嵌入内容入口纳入目录。
- 每个条目包含标准描述、专属属性、规范链接、上下文分类与示例源码。
- 支持关键词搜索、章节筛选、四套视觉风格切换、明暗主题、源码复制与实时预览。
- 对 `head`、`meta`、`script`、`template` 等文档级或非可视元素，展示合法上下文与源码，不伪装成普通控件。

打开 `demo/elements.html` 进入完整元素实验室。元素目录数据位于 `src/element-catalog.js`，来源及规范链接指向 WHATWG；元素清单与简要描述整理自 WHATWG HTML Living Standard 索引（CC BY 4.0）；目录结构数据参考 [HTML Elements 数据集](https://github.com/Karlito8888/html-elements)，该项目代码采用 MIT 许可。

## 安装与使用

```html
<link rel="stylesheet" href="./src/styles.css">
<main data-style="liquid">
  <article class="ui-card">
    <h2>你好，H5</h2>
    <button class="ui-button">按钮</button>
  </article>
</main>
<script type="module">
  import { setStyle, setTheme, toast, dialog, drawer, popover, bottomSheet, notify, modal, confirm, sidebar, tooltip, animate, setRadius, setAccent, setButtonLoading } from "./src/index.js";
  setStyle("liquid");
  setTheme("dark");
  setRadius(18);
  setAccent("#6d5dfc");
  toast("保存成功", { type: "success" });
  dialog({ title: "确认", content: "确定继续吗？", actions: [{ label: "取消", variant: "secondary" }, { label: "确定" }] });
  drawer({ content: "侧边栏内容", side: "right" });
  bottomSheet({ content: "底部抽屉内容" });
  popover(document.querySelector("#trigger"), "浮窗内容");
  setButtonLoading(document.querySelector("button"), true);\n  notify("保存成功", { type: "success" });\n  modal({ title: "详情", content: "可复用弹窗" });\n  sidebar({ title: "设置", content: "侧边栏内容", side: "left" });\n  tooltip(document.querySelector("#help"), "辅助说明");\n  animate(document.querySelector(".ui-card"), "fade-up");
</script>
```

## 文件结构
- `src/tokens.css`：设计 Token。
- `src/themes.css`：四种视觉引擎与暗色主题。
- `src/elements.css`：原生元素基础样式。
- `src/semantic.css`：扩展语义元素。
- `src/components.css`：基础组件与浮层。
- `src/advanced-components.css`：扩展组件。
- `src/interaction-states.css`：七态交互系统。\n- `src/element-variants.css`：原生元素在四种风格下的独立视觉处理。
- `src/index.js`：主题、基础浮层与按钮状态 API。\n- `src/overlays.js`：通知、Banner、Modal、确认框、侧边栏、Tooltip 与动画 API。\n- `src/overlays.css`：四套风格的浮层视觉与动效系统。\n- `demo/overlays.html`：浮层与动画完整实验室。
- `src/element-catalog.js`：115 项 WHATWG 标准元素目录。
- `demo/elements.html` 与 `demo/elements-lab.js`：元素实验室。
- `demo/index.html`：交互式预览。

## 自动检查

仓库级 GitHub Actions 会在 `H5-UI-Kit/**` 变更时运行 JavaScript 语法检查与 115 项目录完整性测试。可在 GitHub 仓库的 Actions 页面查看结果。

## 运行
使用任意静态 HTTP 服务打开 `demo/index.html`。ES Module 不建议通过 `file://` 直接打开。

## 版本
0.4.0 · WHATWG 115 元素实验室、四风格浮层与动效系统。

> 说明：这是持续迭代中的原生 Web UI Kit。当前已写入 GitHub，但尚未在真实浏览器矩阵中完成兼容性与无障碍审计；复杂组件（如完整拖拽表格、树形控件、日期时间选择器）仍可继续扩充。

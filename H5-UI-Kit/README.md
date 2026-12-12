# H5 UI Kit

一个无框架依赖的 HTML5 前端组件库。一个组件可切换四套视觉体系：**Material / Liquid Glass / Flat / Depth**。

## 目录
- src/tokens.css：颜色、圆角、间距、阴影、字体与动效变量
- src/themes.css：四种视觉引擎与亮/暗主题
- src/elements.css：HTML5 原生语义元素、标题、文本、表格、表单、按钮、卡片
- src/components.css：徽标、头像、进度条、骨架屏、弹窗、抽屉、浮窗、Toast、导航、菜单、开关、Tooltip、玻璃/辉光/立体效果
- src/index.js：主题 API 与浮层交互 API
- demo/index.html：交互式预览

## 使用

~~~html
<link rel="stylesheet" href="./src/styles.css">
<div data-style="liquid"><article class="ui-card"><h2>你好，H5</h2><button class="ui-button">按钮</button></article></div>
~~~

四种风格只需修改 data-style：material、liquid、flat、depth。属性可放在根元素，也可放在局部容器上。

## JavaScript API

~~~js
import { setStyle, setTheme, setRadius, setAccent, toast, dialog, drawer, popover } from "./src/index.js";
setStyle("liquid");
setTheme("dark");
setRadius(20);
setAccent("#6d5dfc");
toast("保存成功", { type: "success" });
dialog({ title: "确认", content: "确定继续吗？", actions: [{ label: "取消", variant: "secondary" }, { label: "确定" }] });
drawer({ content: "侧边栏内容", side: "right" });
popover(document.querySelector("#trigger"), "浮窗内容");
~~~

## 设计原则
- CSS 自定义属性统一控制圆角、颜色、间距、阴影、模糊与动效。
- 每个视觉风格均可作用于整个页面或局部容器。
- 原生 HTML 元素优先，避免不必要的框架依赖。
- 支持键盘焦点样式、语义角色、减少动态效果偏好与窄屏布局。
- Liquid Glass 使用渐进增强；不支持 backdrop-filter 的浏览器会回退为普通表面。

## 运行预览
使用任意静态 HTTP 服务打开 demo/index.html（ES module 不建议直接用 file:// 打开）。

## 当前版本
0.1.0 · 初始基础版。后续可扩展 React/Vue 适配器、图标集、日期选择器、树形控件、数据表格、拖拽排序、命令面板、移动端手势与完整无障碍规范。

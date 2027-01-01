# AI Development Studio

多语言 AI 原生开发工作站。完整规划见 [docs/PRD.md](docs/PRD.md)，当前实现范围见 [docs/STATUS.md](docs/STATUS.md)。

现在可用的是 **人工中转模式**（不需要 API Key）和基础的手动编辑。

## 运行

从 GitHub Actions 的 `AI Development Studio` 工作流下载对应平台的产物，或自行构建（需要 Rust 1.89+ 与 Node 22）：

```sh
cd AI-Development-Studio
(cd web && npm ci && npm run build)
cargo build --release
./target/release/ai-dev-studio /你的/项目目录
```

打开终端打印的带 `#token=` 的链接。服务只监听本机 `127.0.0.1`。

### 安卓手机（Termux）

下载 `ai-dev-studio-android-termux-arm64` 产物，解压后：

```sh
chmod +x ai-dev-studio
./ai-dev-studio ~/my-project
```

然后用手机浏览器打开打印的链接。（该产物是静态 aarch64 Linux 程序，尚未在真机上验证。）

## 使用流程

1. 勾选要附带的文件，写任务，生成并复制提示词。
2. 粘贴到任意 AI 网页，把回复整段贴回来。
3. 查看 Diff，勾选批准，执行。
4. 复制结果交还给 AI，重复直到完成。

默认是“仅生成补丁”模式，需要在右上角手动切到“审批后直接修改”。

## 安全边界

- AI 请求不能访问项目外路径、符号链接、`.git` 和常见密钥文件。
- 外发内容会做密钥脱敏，但这是模式匹配，**不保证识别所有密钥**。
- 构建、测试和 Git 操作会执行项目里的代码或仓库配置，**没有沙箱**，每次都需单独批准。只对你信任的项目批准。
- 快照与审计记录存在 `~/.ai-dev-studio/`，其中包含被修改文件的原文。

## 开发

```sh
cargo test && cargo clippy --all-targets -- -D warnings
cd web && npm run build
```

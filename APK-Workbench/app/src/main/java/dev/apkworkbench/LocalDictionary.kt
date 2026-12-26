package dev.apkworkbench

/**
 * Bundled bilingual glossary. No network access, API key or remote service.
 * This is a terminology/phrase dictionary, not a neural MT engine.
 */
object LocalDictionary {
    data class Translation(
        val text: String,
        val direction: String,
        val matchedTerms: Int
    )

    private val zhToEn = linkedMapOf(
        "反编译" to "decompilation", "反汇编" to "disassembly", "逆向分析" to "reverse engineering",
        "应用程序包" to "application package", "安装包" to "APK", "权限审计" to "permission audit",
        "运行时权限" to "runtime permission", "厂商权限" to "OEM permission",
        "网络端点" to "network endpoint", "域名" to "domain name", "连接成功" to "connection successful",
        "连接失败" to "connection failed", "静态分析" to "static analysis", "动态分析" to "dynamic analysis",
        "广告 SDK" to "advertising SDK", "聚合广告" to "ad mediation", "广告联盟" to "ad network",
        "游戏引擎" to "game engine", "游戏资源" to "game assets", "地图资源" to "map assets",
        "纹理" to "texture", "模型" to "model", "网格" to "mesh", "骨骼动画" to "skeletal animation",
        "着色器" to "shader", "材质" to "material", "场景" to "scene", "关卡" to "level",
        "资源包" to "asset bundle", "压缩包" to "archive", "文件目录" to "file tree",
        "清单文件" to "manifest", "清单" to "manifest", "字节码" to "bytecode",
        "虚拟机" to "virtual machine", "类" to "class", "方法" to "method", "字段" to "field",
        "函数" to "function", "变量" to "variable", "字符串" to "string", "数组" to "array",
        "对象" to "object", "接口" to "interface", "注解" to "annotation", "包名" to "package name",
        "调用" to "invoke", "返回值" to "return value", "寄存器" to "register", "指令" to "instruction",
        "跳转" to "branch", "异常" to "exception", "堆栈" to "stack", "堆" to "heap",
        "本地存储" to "local storage", "缓存" to "cache", "数据库" to "database",
        "加密" to "encryption", "解密" to "decryption", "混淆" to "obfuscation",
        "动态加载" to "dynamic loading", "网络请求" to "network request", "服务器" to "server",
        "客户端" to "client", "请求头" to "request header", "响应体" to "response body",
        "接口地址" to "API endpoint", "证书" to "certificate", "签名" to "signature",
        "哈希" to "hash", "校验和" to "checksum", "文件大小" to "file size",
        "版本号" to "version number", "调试" to "debugging", "日志" to "log",
        "错误" to "error", "警告" to "warning", "成功" to "success", "失败" to "failure",
        "未知" to "unknown", "分析报告" to "analysis report", "导出" to "export",
        "导入" to "import", "搜索" to "search", "筛选" to "filter", "设置" to "settings",
        "离线词典" to "offline dictionary", "工具调用" to "tool call", "工具清单" to "tool catalog",
        "参数" to "argument", "参数模式" to "parameter schema", "结构化数据" to "structured data",
        "人工智能" to "artificial intelligence", "模型" to "model", "代理" to "agent",
        "无障碍服务" to "accessibility service", "悬浮窗" to "overlay window",
        "精确位置" to "precise location", "大致位置" to "approximate location",
        "麦克风" to "microphone", "摄像头" to "camera", "联系人" to "contacts",
        "通话记录" to "call log", "短信" to "SMS", "通知" to "notification",
        "存储权限" to "storage permission", "应用可见性" to "package visibility",
        "网络状态" to "network state", "互联网" to "internet", "文件" to "file",
        "文件夹" to "folder", "路径" to "path", "类型" to "type", "名称" to "name",
        "内容" to "content", "文本" to "text", "翻译" to "translation", "中文" to "Chinese",
        "英文" to "English", "自动" to "auto", "开始" to "start", "停止" to "stop",
        "检测" to "check", "连接" to "connection", "地址" to "address", "端口" to "port",
        "协议" to "protocol", "网络" to "network", "安全" to "security", "风险" to "risk",
        "权限" to "permission", "系统" to "system", "应用" to "application",
        "代码" to "code", "资源" to "resource", "图片" to "image", "音频" to "audio",
        "视频" to "video", "地图" to "map", "世界" to "world", "地形" to "terrain",
        "光照" to "lighting", "物理" to "physics", "动画" to "animation",
        "加载" to "load", "保存" to "save", "读取" to "read", "写入" to "write"
    )

    private val enToZh = linkedMapOf(
        "decompilation" to "反编译", "disassembly" to "反汇编", "reverse engineering" to "逆向分析",
        "application package" to "应用程序包", "permission audit" to "权限审计",
        "runtime permission" to "运行时权限", "OEM permission" to "厂商权限",
        "network endpoint" to "网络端点", "domain name" to "域名", "static analysis" to "静态分析",
        "dynamic analysis" to "动态分析", "advertising SDK" to "广告 SDK", "ad mediation" to "聚合广告",
        "ad network" to "广告联盟", "game engine" to "游戏引擎", "game assets" to "游戏资源",
        "map assets" to "地图资源", "texture" to "纹理", "mesh" to "网格", "skeletal animation" to "骨骼动画",
        "shader" to "着色器", "material" to "材质", "scene" to "场景", "level" to "关卡",
        "asset bundle" to "资源包", "archive" to "压缩包", "file tree" to "文件目录",
        "manifest" to "清单文件", "bytecode" to "字节码", "virtual machine" to "虚拟机",
        "class" to "类", "method" to "方法", "field" to "字段", "function" to "函数",
        "variable" to "变量", "string" to "字符串", "array" to "数组", "object" to "对象",
        "interface" to "接口", "annotation" to "注解", "package name" to "包名",
        "invoke" to "调用", "return value" to "返回值", "register" to "寄存器",
        "instruction" to "指令", "branch" to "跳转", "exception" to "异常",
        "stack" to "堆栈", "heap" to "堆", "local storage" to "本地存储",
        "cache" to "缓存", "database" to "数据库", "encryption" to "加密",
        "decryption" to "解密", "obfuscation" to "混淆", "dynamic loading" to "动态加载",
        "network request" to "网络请求", "server" to "服务器", "client" to "客户端",
        "request header" to "请求头", "response body" to "响应体", "API endpoint" to "接口地址",
        "certificate" to "证书", "signature" to "签名", "hash" to "哈希",
        "checksum" to "校验和", "file size" to "文件大小", "version number" to "版本号",
        "debugging" to "调试", "log" to "日志", "error" to "错误", "warning" to "警告",
        "success" to "成功", "failure" to "失败", "unknown" to "未知",
        "analysis report" to "分析报告", "export" to "导出", "import" to "导入",
        "search" to "搜索", "filter" to "筛选", "settings" to "设置",
        "offline dictionary" to "离线词典", "tool call" to "工具调用",
        "tool catalog" to "工具清单", "argument" to "参数", "parameter schema" to "参数模式",
        "structured data" to "结构化数据", "artificial intelligence" to "人工智能",
        "agent" to "代理", "accessibility service" to "无障碍服务",
        "overlay window" to "悬浮窗", "precise location" to "精确位置",
        "approximate location" to "大致位置", "microphone" to "麦克风",
        "camera" to "摄像头", "contacts" to "联系人", "call log" to "通话记录",
        "notification" to "通知", "storage permission" to "存储权限",
        "package visibility" to "应用可见性", "network state" to "网络状态",
        "internet" to "互联网", "file" to "文件", "folder" to "文件夹",
        "path" to "路径", "type" to "类型", "name" to "名称", "content" to "内容",
        "text" to "文本", "translation" to "翻译", "chinese" to "中文",
        "english" to "英文", "auto" to "自动", "start" to "开始", "stop" to "停止",
        "check" to "检测", "connection" to "连接", "address" to "地址",
        "port" to "端口", "protocol" to "协议", "network" to "网络",
        "security" to "安全", "risk" to "风险", "permission" to "权限",
        "system" to "系统", "application" to "应用", "code" to "代码",
        "resource" to "资源", "image" to "图片", "audio" to "音频",
        "video" to "视频", "map" to "地图", "world" to "世界",
        "terrain" to "地形", "lighting" to "光照", "physics" to "物理",
        "animation" to "动画", "load" to "加载", "save" to "保存",
        "read" to "读取", "write" to "写入", "connection successful" to "连接成功",
        "connection failed" to "连接失败", "APK" to "安装包", "DEX" to "DEX 字节码",
        "Smali" to "Smali 汇编", "JSON" to "JSON 数据", "XML" to "XML 文档"
    )

    fun translate(input: String, requestedDirection: String = "auto"): Translation {
        val direction = when (requestedDirection) {
            "zh-en", "en-zh" -> requestedDirection
            else -> if (input.any { it.code in 0x3400..0x9FFF }) "zh-en" else "en-zh"
        }
        val dictionary = if (direction == "zh-en") zhToEn else enToZh
        var output = input
        var matched = 0
        dictionary.entries.sortedByDescending { it.key.length }.forEach { (source, target) ->
            val pattern = if (source.firstOrNull()?.isLetter() == true && source.all { it.code < 128 }) {
                Regex("(?i)(?<![A-Za-z0-9_])${Regex.escape(source)}(?![A-Za-z0-9_])")
            } else Regex(Regex.escape(source), RegexOption.IGNORE_CASE)
            val next = pattern.replace(output) {
                matched++
                if (source.all { it.isUpperCase() || !it.isLetter() }) target.uppercase() else target
            }
            output = next
        }
        return Translation(output, direction, matched)
    }

    fun termCount(): Int = zhToEn.size
}

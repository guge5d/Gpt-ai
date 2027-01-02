# Hua（华文）语言规范 1.0

- 规范状态：Draft（阶段 0）
- 语言版本标识：hua-1
- 源文件扩展名：.hua
- 文件编码：UTF-8
- 目标：定义可确定解析、可静态诊断、可编译到多个后端的核心语言

本规范定义的是编程语言，不是自然语言提示词。任何不符合本规范的普通中文句子都不是有效 Hua 程序。实现必须按本规范解析，不得依赖大模型猜测用户意图。

> 实现进度说明：当前仓库的 compiler 0.2.0 实现变量/常量、基础表达式、函数调用语句、如果/否则；已加入实验性 Typed IR lowering、IR 验证器及 IR→JavaScript 后端。其余 1.0 语法仍属于规范目标，不代表已经实现。

## 1. 一致性术语

- 必须：符合规范的实现不可省略。
- 不得：符合规范的实现不可执行该行为。
- 可以：实现允许提供，但必须保持兼容。
- 未定义：规范不承诺行为；编译器应尽可能诊断，而不是静默生成不同后端语义。

## 2. 文件与字符模型

2.1 源文件必须为 UTF-8。非法 UTF-8 输入应产生词法错误。

2.2 标识符按 Unicode 字符处理。实现应保留原始拼写，并在符号比较时使用 Unicode NFC 规范化形式；规范化后相同的标识符视为同一名称。若文件中出现规范化冲突，必须给出诊断。

2.3 关键字按完整词元识别，不允许关键字作为普通标识符。关键字区分大小写；中文关键字无大小写问题。

2.4 行列位置以从 1 开始的行号和 Unicode 码点列号表示。底层还应保存 UTF-8 字节偏移；输出到 JavaScript 调试协议时，再转换为 UTF-16 偏移。

## 3. 空白、换行与代码块

3.1 空格用于分隔词元。制表符 TAB 在 1.0 中禁止用于缩进，出现时产生 HUA-L001。

3.2 顶层语句必须从第 1 列开始。代码块采用缩进表示，每级缩进固定为 4 个 ASCII 空格。一个块内部缩进必须一致；不得混用其他缩进宽度。

3.3 以全角冒号 ： 或半角冒号 : 结束的控制语句头，下一条非空、非注释行必须比当前行多缩进一级。块结束时必须回到父级缩进。意外缩进或缺少块内容属于语法错误。

3.4 换行结束一条普通语句。括号 ()、[]、{} 内可跨行，行结束不终止表达式；反斜线续行不属于 1.0 语法。

3.5 不要求分号。分号在 1.0 中保留，不作为语句分隔符。

## 4. 注释

- 单行注释以 # 开始，直到行尾。
- 注释可以单独成行或出现在语句末尾。
- 1.0 不定义块注释。
- 注释不参与表达式求值，但应保留在格式化器/编辑器可用的语法树附属信息中。

## 5. 词法单元

### 5.1 标识符

标识符首字符必须为 Unicode 字母或下划线；后续字符可以是 Unicode 字母、组合标记、数字或下划线。允许中文、英文和数字混合，例如 用户年龄、user_name、第2项。
零宽连接符/非连接符、双向控制符及其他不可见格式控制字符不得出现在标识符中；实现不得仅依赖会接受 Unicode Identifier Ignorable 字符的通用标识符判定函数。

不允许标识符以数字开头，不允许空白和标点出现在标识符内部。

### 5.2 数字

1.0 支持十进制整数和小数，可选指数部分，例如 18、3.14、1.2e3、6E-2。不支持千位分隔符。数字字面量不得包含 NaN 或 Infinity；溢出或非有限数值必须诊断。

数字运行时语义采用 IEEE-754 binary64，以保持 JS 核心后端的一致性。整数精度边界之外的精确整数场景由后续 BigInt 扩展定义，1.0 不保证。

### 5.3 文本

支持单引号、双引号和中文引号「...」。三种形式均表示同一种文本类型。支持以下转义：\\ 表示反斜线，\n 表示换行，\r 表示回车，\t 表示制表符，\' 表示单引号，\" 表示双引号，\{ 和 \} 表示字面花括号；不合法转义产生词法错误。

「你好，{姓名}」支持文本插值，其中花括号内是普通 Hua 表达式；字面量花括号通过转义表示。插值表达式必须在编译期成功解析，且结果类型必须为文本；其他类型需显式调用转文本。

### 5.4 布尔与空值

- 真 表示布尔真。
- 假 表示布尔假。
- 空 表示空值。

不得将这些字面量当作变量名。

## 6. 关键字与保留字

1.0 核心关键字：

- 声明：定义、常量
- 控制：如果、否则如果、否则、当、重复、次、遍历、在
- 函数：函数、返回
- 模块：导入、从、导出
- 异步：异步、等待
- 异常：尝试、捕获、最终、抛出
- 流程：跳出、继续
- 类型：数字、文本、布尔、空值、数组、对象、任意
- 逻辑：且、或、非

内置函数名不是保留关键字；它们属于标准库符号。首期标准输出函数统一命名为 显示，不在示例中混用“输出”等别名。

保留字列表一经发布为稳定 1.x 语言版本，不得在不升级语言主版本的情况下改变其语义。

## 7. 类型系统

### 7.1 内置类型

| Hua 类型 | 含义 | 初始后端表示 |
|---|---|---|
| 数字 | binary64 数值 | JavaScript Number；PHP 表示需保持可观察语义 |
| 文本 | Unicode 文本序列 | JavaScript String；PHP string |
| 布尔 | 真/假 | JavaScript boolean；PHP bool |
| 空值 | 单一空值 | JavaScript null；PHP null |
| 数组 | 有序索引集合 | JavaScript Array；PHP list 适配 |
| 对象 | 键值对象 | JavaScript plain object；PHP associative structure |
| 任意 | 静态类型未知/动态值 | 后端动态值 |

函数值作为内部类型存在；1.0 不要求用户书写函数类型标注。

### 7.2 类型标注与推导

变量/常量可以显式声明类型，也可以从初始化表达式推导：
    定义 用户年龄 为 数字 = 18
    定义 用户名 = 「小明」
    常量 已启用 为 布尔 = 真

变量声明必须有初始化表达式。常量必须且只能初始化一次。未标注类型的声明按初始化表达式推导；推导结果不确定时为 任意 并产生可配置警告。

### 7.3 类型检查

- 赋值时，右侧类型必须可赋给左侧类型。
- 数字不自动转换为文本，文本不自动转换为数字。
- 条件表达式必须为布尔；不得把非空值或数字隐式当布尔。
- 算术运算符的操作数必须为数字。
- 加号只接受两个数字或两个文本；不支持混合隐式拼接。
- 比较运算符只接受兼容类型。
- 相等比较按类型和值进行严格比较：数字按 IEEE-754 数值相等（NaN 与任何值均不相等，正零与负零相等）；文本按 Unicode 码点序列比较；布尔按真假比较；空值只等于空值；数组、对象和函数按引用身份比较。
- 任意允许延迟到运行时检查，但编译器必须保留不确定性诊断。

### 7.4 数组和对象

1.0 支持数组字面量 [表达式, ...]、对象字面量 {键: 表达式, ...}、数组索引访问和对象成员访问。对象键可以是标识符或文本字面量。对象字面量中的重复键产生诊断。数组索引必须是非负整数；越界访问产生 HUA-R001。文本索引在 1.0 中不支持，文本长度由长度函数按 Unicode 码点数量计算。

## 8. 运算符与优先级

从高到低：

| 优先级 | 运算 | 结合性 |
|---:|---|---|
| 1 | 括号、函数调用、成员访问、索引 | 左到右 |
| 2 | 一元正负、非、! | 右到左 |
| 3 | 乘、除、取余 | 左到右 |
| 4 | 加、减 | 左到右 |
| 5 | 小于、小于等于、大于、大于等于 | 不允许链式比较 |
| 6 | 等于、不等于 | 不允许链式比较 |
| 7 | 且、&& | 左到右，短路 |
| 8 | 或、|| | 左到右，短路 |

符号比较运算符与中文比较词具有相同语义。且和或必须短路求值。比较结果为布尔值。所有数字运算必须产生有限 binary64 结果。除数为正零或负零、运算溢出为 Infinity，或运算产生 NaN 时，运行时抛出 HUA-R001 数值错误；后端不得返回 Infinity/NaN 继续传播。

## 9. 声明、赋值和表达式语句

### 9.1 变量与常量

语法：
    定义 标识符 [为 类型] = 表达式
    常量 标识符 [为 类型] = 表达式

示例：
    定义 用户年龄 为 数字 = 18
    常量 应用名称 为 文本 = 「华文」

### 9.2 赋值

支持标识符、对象属性和数组索引作为赋值目标：
    用户年龄 = 用户年龄 + 1
    对象.属性 = 表达式
    数组[索引] = 表达式

1.0 不支持 += 等复合赋值运算符。

### 9.3 表达式语句

函数调用可作为语句。其他没有副作用的表达式单独成行应产生 HUA-S006 警告，避免无效语句被误认为程序输出。

## 10. 流程控制

### 10.1 条件

    如果 表达式：
        ...
    否则如果 表达式：
        ...
    否则：
        ...

条件必须是布尔表达式。每个分支必须拥有缩进块。可有零个或多个否则如果，最多一个末尾否则。

### 10.2 当循环

    当 表达式：
        ...

每轮开始前求值条件；条件为真执行循环体。条件必须是布尔值。

### 10.3 重复循环

    重复 表达式 次：
        ...

次数表达式必须为数字，运行时按非负整数规则取值；次数表达式必须在运行时求值一次，结果必须是有限的非负整数；负数、非整数或非有限值产生 HUA-R001，不得取整、截断或静默改成无限循环。

### 10.4 遍历

    遍历 项目 在 集合：
        ...

集合必须是数组或可遍历对象。数组按索引升序；对象按键的 Unicode 码点序列升序遍历，以避免 JavaScript 与 PHP 对整数形态键的原生枚举顺序差异。每轮循环为循环变量建立独立绑定，闭包捕获该轮的值。

### 10.5 流程控制语句

- 跳出：退出最近一层循环。
- 继续：进入最近一层循环的下一轮。
- 在循环外出现时产生语义错误。

## 11. 函数

函数声明：
    函数 名称(参数1: 类型, 参数2: 类型) 返回 类型：
        ...
        返回 表达式

返回类型可以省略并通过返回语句推导；无返回值函数的返回类型为 空值。参数类型标注在 1.0 中必需，默认参数、可变参数和重载不属于 1.0。

函数调用采用 名称(实参, ...)。实参数量必须与声明匹配。函数名遵循模块作用域规则。返回语句只能出现在函数体内。省略返回类型时按所有返回路径推导；没有返回值的路径统一视为空值，混合返回值与空值且无法推导为同一类型时产生 HUA-S003。异步函数声明的返回类型表示等待后的结果类型；调用异步函数得到任务值，等待该任务才得到声明的结果类型。

## 12. 模块

    导入 名称 从 「相对路径.hua」
    导出 名称

模块路径相对项目根目录解析；不得通过 .. 越出项目根目录。导入图必须检测循环依赖并输出完整路径诊断。路径引用大小写必须与实际文件完全一致，以保证跨平台可移植。

## 13. 异步与异常

异步函数写作：
    异步 函数 名称(...) 返回 类型：
        ...

等待表达式只能在异步函数内部使用。1.0 采用 Promise 风格完成/失败语义；后端必须保证异常传播可观察。

异常结构：
    尝试：
        ...
    捕获 错误变量：
        ...
    最终：
        ...

尝试后至少有一个捕获或最终块。捕获变量只在捕获块内有效。最终块在所有正常/异常离开路径执行。

## 14. 内置标准库首期约定

- 显示(值...)：将值写入 IDE 控制台；多个参数按空格分隔。
- 长度(集合或文本)：数组返回元素数量，对象返回键数量，文本返回 Unicode 码点数量。
- 转数字(值)：数字原样返回；布尔真/假分别转换为 1/0；文本必须完整匹配 Hua 数字字面量格式且结果有限，否则抛出 HUA-R001。
- 转文本(值)：文本原样返回；数字使用最短往返十进制表示；布尔转换为 真/假；空值转换为 空；数组和对象按键稳定排序输出紧凑 JSON 风格文本；函数值不能转换并抛出 HUA-R001。
- 转布尔(值)：布尔原样返回；数字仅在非零且有限时为真，零为假；文本只接受 真、假、true、false 四种完整值（英文不区分大小写）；其他值抛出 HUA-R001。
- 等待毫秒(数字)：异步等待，单位毫秒；参数必须是有限非负整数，且只能在异步上下文中调用。

标准库函数需有统一签名、错误模型和跨后端一致性测试。网络、文件、剪贴板和设备能力不得作为无授权的全局内置能力暴露。

## 15. HTML 与 CSS 文件关系

Hua 1.0 的核心语法主要描述程序逻辑。HTML 和 CSS 作为项目中的独立结构化文档处理，使用各自的 HTML/CSS 解析模型与诊断；不得把任意 HTML 或 CSS 文本伪装成 Hua 语法。后续如增加中文页面/样式 DSL，必须另行定义版本化子规范及无损互操作规则。

Hua 代码可以通过受控标准库 API 引用页面元素和样式，但 API 形状必须在 Web 运行时规范中定义。

## 16. 语义一致性

所有目标后端必须遵守相同的类型规则、显式转换、短路求值、控制流、异常传播、数组遍历顺序、常量/变量可变性、模块可见性和空值/严格相等语义。

后端无法实现某项语言语义时，必须在编译期报告后端能力错误；不得悄悄降级成不同语义。

## 17. 诊断代码命名空间

| 代码 | 类别 | 含义 |
|---|---|---|
| HUA-L001 | 词法 | 禁止的 TAB 缩进 |
| HUA-L002 | 词法 | 非法字符/编码 |
| HUA-L003 | 词法 | 字符串未闭合或转义非法 |
| HUA-L004 | 词法 | 源文件、字符串、词元或语法节点超过编译资源上限 |
| HUA-P001 | 语法 | 期待表达式 |
| HUA-P002 | 语法 | 代码块缩进错误 |
| HUA-P003 | 语法 | 缺少块或语句分隔 |
| HUA-P004 | 语法 | 语法嵌套或语法树深度超过编译上限 |
| HUA-S001 | 语义 | 重复声明 |
| HUA-S002 | 语义 | 未定义名称 |
| HUA-S003 | 语义 | 类型不兼容 |
| HUA-S004 | 语义 | 非法 return/await/break/continue |
| HUA-S005 | 语义 | 函数调用参数错误 |
| HUA-S006 | 语义 | 无副作用表达式语句 |
| HUA-B001 | 后端 | 当前后端不支持所需语义 |
| HUA-R001 | 运行 | 标准库或运行时错误 |

每条诊断至少包含 code、severity、message、file、start、end；可以附加 notes、fixes、related 和 generatedLocation。

## 18. 语法示例

    常量 应用名称 为 文本 = 「华文演示」
    定义 用户年龄 为 数字 = 18

    如果 用户年龄 大于等于 18：
        显示(「你已经成年」)
    否则：
        显示(「你还未成年」)

    函数 计算含税价格(金额: 数字, 税率: 数字) 返回 数字：
        返回 金额 * (1 + 税率)

    定义 总价 为 数字 = 计算含税价格(100, 0.13)
    显示(「{应用名称}：{转文本(总价)}」)

## 19. 兼容性与版本策略

- 语言版本是项目元数据的一部分。
- 编译器必须拒绝不支持的主版本。
- 向 1.x 增加不冲突语法可以提升次版本；改变既有语义或删除关键字必须提升主版本。
- 解析器不得通过启发式猜测自动切换语法版本。
- 测试样例按语言版本分组，旧版本回归测试不得随意删除。
- 本草案在冻结前允许调整；冻结后变更应通过 ADR 和版本策略管理。


## 20. 核心语法 EBNF

本节给出 1.0 核心语法的规范化语法骨架。词法阶段先将冒号统一为 COLON；中文逗号不是参数分隔符，参数和数组元素统一使用 ASCII 逗号。NEWLINE、INDENT、DEDENT 由缩进扫描器生成。空行和注释行不产生语句节点。

    Program         ::= { NEWLINE | Statement }
    Statement       ::= VariableDecl NEWLINE
                      | ConstantDecl NEWLINE
                      | Assignment NEWLINE
                      | IfStatement
                      | WhileStatement
                      | RepeatStatement
                      | ForEachStatement
                      | FunctionDecl
                      | ReturnStatement NEWLINE
                      | BreakStatement NEWLINE
                      | ContinueStatement NEWLINE
                      | ThrowStatement NEWLINE
                      | TryStatement
                      | ImportStatement NEWLINE
                      | ExportStatement NEWLINE
                      | CallStatement NEWLINE

    Block           ::= NEWLINE INDENT Statement { Statement } DEDENT

    VariableDecl    ::= "定义" Identifier [ "为" Type ] "=" Expression
    ConstantDecl    ::= "常量" Identifier [ "为" Type ] "=" Expression
    Assignment      ::= Assignable "=" Expression
    Assignable      ::= Identifier
                      | PostfixExpression "." Identifier
                      | PostfixExpression "[" Expression "]"

    IfStatement     ::= "如果" Expression COLON Block
                        { "否则如果" Expression COLON Block }
                        [ "否则" COLON Block ]
    WhileStatement  ::= "当" Expression COLON Block
    RepeatStatement ::= "重复" Expression "次" COLON Block
    ForEachStatement ::= "遍历" Identifier "在" Expression COLON Block

    FunctionDecl    ::= [ "异步" ] "函数" Identifier
                        "(" [ ParameterList ] ")"
                        [ "返回" Type ] COLON Block
    ParameterList   ::= Parameter { "," Parameter }
    Parameter       ::= Identifier ":" Type

    ReturnStatement ::= "返回" [ Expression ]
    BreakStatement  ::= "跳出"
    ContinueStatement ::= "继续"
    ThrowStatement  ::= "抛出" Expression
    TryStatement    ::= "尝试" COLON Block
                        [ "捕获" Identifier COLON Block ]
                        [ "最终" COLON Block ]
    ImportStatement ::= "导入" Identifier "从" TextLiteral
    ExportStatement ::= "导出" Identifier
    CallStatement   ::= PostfixExpression

    Type            ::= "数字" | "文本" | "布尔" | "空值"
                      | "数组" [ "<" Type ">" ]
                      | "对象" | "任意"

    Expression      ::= OrExpression
    OrExpression    ::= AndExpression { ("或" | "||") AndExpression }
    AndExpression   ::= EqualityExpression { ("且" | "&&") EqualityExpression }
    EqualityExpression ::= RelationalExpression
                           [ ("等于" | "不等于" | "==" | "!=")
                             RelationalExpression ]
    RelationalExpression ::= AdditiveExpression
                             [ ("小于" | "小于等于" | "大于" | "大于等于"
                               | "<" | "<=" | ">" | ">=")
                               AdditiveExpression ]
    AdditiveExpression ::= MultiplicativeExpression
                           { ("+" | "-") MultiplicativeExpression }
    MultiplicativeExpression ::= UnaryExpression
                                 { ("*" | "/" | "%") UnaryExpression }
    UnaryExpression ::= [ "+" | "-" | "非" | "!" ] UnaryExpression
                      | PostfixExpression
    PostfixExpression ::= PrimaryExpression
                         { "(" [ ArgumentList ] ")"
                         | "." Identifier
                         | "[" Expression "]" }
    ArgumentList    ::= Expression { "," Expression }

    PrimaryExpression ::= NumberLiteral
                        | TextLiteral
                        | "真" | "假" | "空"
                        | Identifier
                        | ArrayLiteral
                        | ObjectLiteral
                        | "(" Expression ")"
    ArrayLiteral    ::= "[" [ Expression { "," Expression } ] "]"
    ObjectLiteral   ::= "{"
                        [ Property { "," Property } ]
                        "}"
    Property        ::= ( Identifier | NonInterpolatedTextLiteral ) COLON Expression

补充约束：

词法终结符 Identifier、NumberLiteral、TextLiteral 及结构终结符 NEWLINE、INDENT、DEDENT 由第 2 至 5 节定义。CallStatement 使用 PostfixExpression，但必须至少包含一次函数调用后缀；仅有成员/索引访问不构成有效调用语句。

1. 关系比较和相等比较各最多出现一次，禁止 a < b < c 形式；需要组合时必须使用 且/或。
2. 赋值不是表达式，不能嵌入条件、函数实参或其他表达式。
3. CallStatement 只接受函数调用；普通无副作用表达式语句产生 HUA-S006。
4. TryStatement 至少包含捕获或最终中的一个；两者顺序固定为捕获后最终。
5. FunctionDecl 的参数在 1.0 中必须显式标注类型；返回类型可以省略。
6. ObjectLiteral 的属性按源码顺序求值；对象遍历顺序按第 10.4 节定义。对象属性名必须是标识符或不含插值的文本字面量。
7. 字符串词元由词法器切分为文本片段和插值片段；插值片段中的花括号内容递归使用 Expression 语法。
8. COLON 接受 ASCII 冒号或全角冒号；两者在 AST 中归一化为同一种标点。
9. 关键字按最长完整词元识别；例如 否则如果 是一个关键字，不拆成两个独立关键字。

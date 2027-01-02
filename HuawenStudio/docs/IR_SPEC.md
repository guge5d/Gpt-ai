# Hua 统一中间表示（IR）规范

- 文档版本：1.0-draft
- IR 标识：hua-ir-1
- 面向：Hua 编译器核心与目标后端
- 设计：typed structured IR（带类型信息的结构化 IR），首期不要求 SSA

## 1. 目标

IR 是 Hua AST 与目标后端之间稳定的语义契约。各后端只能消费 IR，不得自行重新解释 Hua 文本。IR 必须表达 Hua 1.0 核心语义，保留源文件、源范围、符号和节点身份，可验证、可序列化、可快照测试，并对后端不支持的能力给出显式诊断。

## 2. 顶层模型

    IRModule
      - irVersion
      - sourceModuleId
      - modulePath
      - imports[]
      - exports[]
      - declarations[]
      - symbols[]
      - sourceFiles[]
      - capabilityRequirements[]

每个 IR 节点至少包含：
- nodeId：本次编译快照内唯一 ID。
- kind：节点种类。
- source：源文件 ID、起止字节偏移、起止行列。
- type：语义类型；无值语句为 Void。
- originNodeIds：可追溯的 AST 节点 ID 列表。

nodeId 无需跨编译永久稳定；跨编译关联依赖 source file identity、源范围和语义指纹，不能只依赖行号。

## 3. 类型表示

首期类型标签：
- Number
- Text
- Boolean
- Null
- Array(elementType or Any)
- Object
- Function(parameters, returnType, async)
- Any
- Void

类型结构必须能区分静态已知和动态未知。Any 不能被误报为强类型；后端需要时可插入运行时检查节点。

## 4. 符号模型

Symbol 至少包含 symbolId、nameOriginal、nameNormalized、symbolKind（variable / constant / parameter / function / import）、declaredType、inferredType、scopeId、mutability、declarationSource、visibility 和 moduleId。

名称引用在语义分析后应解析为 symbolId；后端不得再按字符串猜测作用域绑定。

## 5. 节点类别

### 5.1 模块和声明

- Module
- Import
- Export
- VariableDeclaration
- ConstantDeclaration
- FunctionDeclaration
- Parameter

声明节点包含名称、symbolId、类型、初始化表达式和可变性信息。

### 5.2 表达式

- Literal
- IdentifierReference
- ArrayLiteral
- ObjectLiteral
- UnaryExpression
- BinaryExpression
- CallExpression
- MemberAccess
- IndexAccess
- InterpolatedText
- AwaitExpression

每个表达式必须有确定类型。BinaryExpression 的 operator 使用规范化枚举，例如 Add、Subtract、Multiply、Divide、EqualStrict、GreaterOrEqual、LogicalAnd。不得在不同后端中将同一运算符解释为不同语义。

### 5.3 语句和控制流

- ExpressionStatement
- Assignment
- If
- While
- Repeat
- ForEach
- Return
- Break
- Continue
- Throw
- TryCatchFinally
- Block

所有循环和控制流节点应有显式 body、source 和作用域信息。Break/Continue 在语义分析后绑定到目标循环 ID，避免嵌套循环时生成错误跳转。

### 5.4 运行时内置能力

标准库调用仍表示为 CallExpression，但函数符号应标记为内置符号并携带 capability，例如 ConsoleOutput、Timer。文件、网络、设备 API 必须声明额外 capability，不得因普通函数调用绕过授权。

## 6. 示例 IR

以下为概念性 JSON 展示，不作为最终序列化 Schema：

    {
      "irVersion": "hua-ir-1",
      "kind": "Module",
      "modulePath": "src/main.hua",
      "declarations": [
        {
          "nodeId": "n1",
          "kind": "VariableDeclaration",
          "name": "用户年龄",
          "symbolId": "s1",
          "type": "Number",
          "mutable": true,
          "initializer": {
            "nodeId": "n2",
            "kind": "Literal",
            "valueType": "Number",
            "value": 18,
            "type": "Number"
          }
        },
        {
          "nodeId": "n3",
          "kind": "If",
          "condition": {
            "nodeId": "n4",
            "kind": "BinaryExpression",
            "operator": "GreaterOrEqual",
            "left": {
              "nodeId": "n5",
              "kind": "IdentifierReference",
              "symbolId": "s1",
              "type": "Number"
            },
            "right": {
              "nodeId": "n6",
              "kind": "Literal",
              "valueType": "Number",
              "value": 18,
              "type": "Number"
            },
            "type": "Boolean"
          },
          "thenBlock": [],
          "elseBlock": []
        }
      ]
    }

实际序列化格式、字段命名和 Schema 校验器由实现阶段确定，但不得违反本文件的语义契约。

## 7. 求值语义

- 二元表达式按语言规范的优先级与结合性构建。
- LogicalAnd / LogicalOr 必须短路。
- 调用参数按源代码从左到右求值。
- 数组元素和对象属性按源代码顺序求值。
- 赋值右侧先求值，再写入目标位置。
- 成员/索引访问失败按标准运行时诊断处理。
- Await 仅可位于异步函数作用域。
- Throw 进入最近的可捕获异常边界；Finally 语义必须在所有离开路径执行。

## 8. 结构化控制流

首期使用结构化 IR，保留 If、While、Repeat、ForEach 等高层节点。若后续需要优化器，可增加控制流图/SSA 层，但应通过独立版本化或显式转换，不得让首期后端依赖尚未实现的优化器。

## 9. Source Map 契约

每个 IR 节点有源范围；生成代码时，每个输出片段记录来源 IR nodeId 与 source range。后端生成器输出的映射片段由统一 Source Map 汇总器合并。对由多个源节点合成的输出，来源列表应完整；无可靠映射的输出标记为 synthetic。

## 10. 后端能力模型

后端声明支持的 IR 版本区间、支持的节点 kinds、支持的类型、支持的运行时 capability 和不支持节点的处理策略。

后端能力不足时，在生成前运行 IR Validator，并输出 HUA-B001。不得在生成阶段静默跳过节点。

## 11. 规范化与确定性

- 对象/模块/声明输出顺序稳定。
- 生成器不得依赖哈希表随机迭代顺序。
- 数字、文本和转义输出使用固定规则。
- 输出换行统一采用 LF；编码 UTF-8。
- 编译元数据单独记录，不能污染目标源码的确定性比较。
- 同版本生成器对同一 IR 输入必须产生相同的目标代码字节序列。

## 12. IR 验证器

验证器至少检查 nodeId 唯一、IdentifierReference 均指向已定义 symbolId、类型与操作符兼容、Break/Continue 目标存在且为祖先循环、Return 处于函数体内且返回类型兼容、Await 处于 async function、模块引用有效、所需 capability 已获允许，以及所有节点都有有效 source 或明确 synthetic 标志。当前实现的验证器采用显式栈迭代遍历，并限制节点数；超过上限返回 HUA-IR004。

## 13. 兼容性

IR 版本与 Hua 语言版本、编译器版本和后端版本分别管理。改变节点语义、删除节点或改变必需字段必须升级 IR 主版本。后端必须拒绝不支持的 IR 主版本。

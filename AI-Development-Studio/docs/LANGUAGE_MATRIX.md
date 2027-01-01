# Language Support Matrix

Each adapter owns project detection, file semantics, language-server integration, formatting, diagnostics, build/test commands and risk rules. Missing toolchains must be reported, never silently replaced by generic execution.

| Language | Project/toolchain detection | Intelligence | Validation |
|---|---|---|---|
| HTML | static site, Vite, framework manifests | HTML LS, DOM preview | HTML validation, browser preview |
| CSS | stylesheets, PostCSS, Tailwind | CSS LS, cascade awareness | stylelint, responsive/visual regression |
| JavaScript | package.json, lockfiles, browser/Node | TypeScript/JavaScript LS | ESLint, typecheck, unit tests |
| PHP | composer.json, framework manifests | PHP language server | Composer, PHPStan/Psalm, PHPUnit |
| C++ | CMake, Meson, compile_commands | clangd | compiler diagnostics, CTest, sanitizers |
| C# | .sln, .csproj, global.json | Roslyn / C# LS | dotnet build/test, analyzers |
| Rust | Cargo.toml, workspace manifests | rust-analyzer | cargo fmt/check/clippy/test |
| Java | Maven/Gradle manifests | JDT LS | compile, Checkstyle, JUnit |
| Lua | rockspec, .luarc.json, runtime hints | Lua LS | luacheck, formatter, runtime tests |

Adapters report versions, executable paths, project root, capabilities and unavailable checks. Commands are proposed and policy-checked before execution.
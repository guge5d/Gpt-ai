fn main() {
    // 未构建前端时也能编译；首页会给出提示
    std::fs::create_dir_all("../../web/dist").expect("无法创建 web/dist");
    println!("cargo:rerun-if-changed=../../web/dist");
}

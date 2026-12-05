# ROADMAP E5：release R8 规则（minify + shrinkResources）。
#
# 本项目无反射/JNI/序列化库消费自定义类名（grep 核查：无 Class.forName/getMethod/
# newInstance/Reflection；protocol 的 JSON 走 org.json，仅系统类），Compose 走
# R8 内置规则。因此保持最小规则集：不加多余 keep，让 R8 充分收缩优化。
#
# 如后续引入反射消费点（如插件/序列化框架），在此追加对应 keep 规则并在
# RELEASE-CHECKLIST 中补 release 包冒烟项。

# org.json（Android 平台自带，AndroidX/AGP 已带系统库 keep；此处显式声明防
# 依赖变化时 R8 剥离云端响应模型字段访问）。
-keep class org.json.** { *; }
-keepclassmembers class org.json.** { *; }

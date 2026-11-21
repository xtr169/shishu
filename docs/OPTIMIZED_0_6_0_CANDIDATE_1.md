# 拾数 0.6.0 保守优化候选1交付记录

2026-11-21，本次单独授权的构建与静态/宿主验收已完成。仅供用户自愿复测；没有确认原设备冷启动故障已修复。第八轮“未构建 optimized”仍是正确历史记录，本报告不改写它。

候选目录：`dist/0.6.0-optimized-candidate1/`。APK：`MathStudyApp-0.6.0-optimized-local.apk`，**3,604,998 字节**；SHA256：

```text
d46a2b44cb366a67c57abfad2330bb0bb61c6d81fc62121fb1355c1d327eb736
```

原普通包仍在 `dist/0.6.0/MathStudyApp-0.6.0-debug.apk`，20,068,525 字节，SHA256 `c9982113e4e6291c50c88f3015f5a27d832329a783cbe64bb8a92cd532d0457d`。候选减少 **16,463,527 字节（82.04%）**。没有把普通包改名，也没有交付原 app/build 中 SHA256 `cafea4fee21f72db510dcff8b39ea815f114199df12644c4e37122d31aac2372` 的 0.5.0/code7 缓存。

实际源码与构建：

- 分支 `build/0.6.0-optimized-candidate1`，构建时 clean HEAD **`0e5b981b5fbfb55e5c05a4a98d96db4e7781d0f1`**；APK 内 `META-INF/version-control-info.textproto` 的 revision 与它一致。交付文档提交另记在候选目录 `delivery-commit.txt`。
- 相对普通包源码 `b7a11f7189ee081c0bfeb06cbb1842316502d130` 只有文档差异；191 个版本化业务/构建输入文件聚合 SHA256 均为 `3b6a241d977f394d25bd23dcbcff1ec35fea0cd2357ba84914c429803d3b1b13`。本次没有修改业务、schema、版本、打包器或守卫。选择 optimized 变体会改变有效编译选项和依赖（debug 专用工具不包含在内），不意味着两个变体的全部有效输入相同。
- 官方 SDK34 android.jar SHA256：`6cea1df3efb77103ac3e2beb9bf4718964b0e0869ab16d39d29d5cbae1c147ad`。Gradle8.10.2、AGP8.7.3、R8 8.7.18、JDK17；沿用项目 ARM 兼容工具链，不是完整官方 ARM SDK。
- 保持 `cn.shishu.study`、0.6.0/code8、min26/target34、Room6 和新知识功能。代码/资源裁剪 ON，`-dontoptimize`、`-dontobfuscate` 有效且无 `-dontshrink`；非 debuggable，profileable shell。仅沿用原本地测试签名，没有商店签名。

实际运行与结果（完整日志在 `.orchestration/i09/`，核验材料也归档在候选目录）：

| 验证 | 本次结果 |
| --- | --- |
| `tools/build.sh :core:test --rerun :core:startupProbeJar :app:assembleOptimized :app:lintOptimized` | 成功，5m40s；61任务中31执行、30复用；minify/shrink/package 均实际执行 |
| core 测试 XML | 35 suites / 275 tests / 0 failures / 0 errors / 0 skipped；报告时间均晚于本次启动 |
| Lint optimized | 0错误、1警告：`UnusedAttribute`，profileable shell 仅API29及以上生效；未屏蔽警告 |
| aapt2、`inspect_apk.py --variant optimized --mapping ...` | 包名/版本/SDK/标志通过；9,074 DEX定义、7个严格校验的R8 API桩；Room/Worker/知识结构序列化器保留 |
| 资源与构建来源 | 13 prompts 和所有打包离线数学文件逐字节匹配源码；Room6导出与本次生成实现一致；APK内Git revision匹配构建记录 |
| `zipalign -c 4`、`apksigner verify --verbose --print-certs` | 通过；另行验签普通包后独立比较，证书相同 |
| `check_startup_apk.py` + 本次 mapping | 14个精确启动DEX入口通过；不代表入口执行成功 |
| `test_startup_guards.py` / `test_apk_guards.py` / `test_knowledge_apk_guards.py` | 25 / 35 / 9 项负向检查通过；未修改APK或放宽断言 |
| R8 configuration/usage/seeds/resources | 五份新报告齐全；DEX marker匹配 mapping ID `6436a29`；关键保留规则及seeds通过，usage记录17,682个移除类，资源报告173项可达/95项不可达 |
| `test_optimized_core.py --output .orchestration/i09/optimized-core-probe` | official-full/official-compat，各有/无ClassValue共4组均exit0，每组通过3个合成启动场景；full仅是工具原有宿主对照，不改变APK保守配置 |
| 原打包器保留/架构/隐私检查 | 13份固定APK/mapping及全部旧包证书、收录/核对/方法/知识/后台5项架构、源码/APK隐私扫描均通过 |
| `sha256sum -c .orchestration/i09/preserved-dist.sha256` | 旧97个文件全部通过，普通包/build-info/INSTALL/OPTIMIZED-NOT-BUILT/旧mapping等均未改写 |

签名证书 SHA256：`d195de18bc1483fa98a523269fc7ed56118ec5bda2ee2eba18466911c1b910ae`。候选 APK 与本次 assemble 输出逐字节相同；独立目录包含 `.sha256`、签名、版本与启动审计、五份R8报告gzip副本、源码输入清单/build-info、测试与Lint材料、中文安装说明及普通版回退链接。未调用会重写旧目录的原打包器或 `record_build_info.py --variant optimized`，私钥没有复制到交付目录。

安装前先在现有应用导出完整本地备份，再由用户自愿同签名同版本覆盖安装；**不卸载、不清数据**。只建议自愿冷启动并确认原题库和知识页；普通debug继续保留，可同版覆盖回退。若系统拒绝覆盖，保留现有应用与数据，不以卸载/清数据解决。

没有 Android ART、设备、模拟器、instrumentation、真实 Room/Keystore 启动与覆盖升级验收；没有操作手机、私有题库或真实模型。此前 loader/R8库模型缺陷修正仍保留，但不证明原设备闪退根因已经定位，也不证明此候选已修好或适用于所有设备。没有push、全局配置改动或递归/并行开发代理。

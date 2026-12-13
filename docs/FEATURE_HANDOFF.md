# 功能交接与版本适配说明

最后核对日期：2026-12-13。本文面向后续维护者，说明当前实现、验证程度、代码入口和修改方法。功能行为以源码为准，发布版本以 GitHub Release 和 `app/build.gradle.kts` 为准。

## 1. 发布基线和当前状态

已发布基线为 `v3.1`，提交 `88bcddbc6693df23ac5290efa0ed695a58e89f5a`。本文随其后的说明文案和卡卡调度修改提交；新增卡卡逻辑通过离线测试不代表已完成真实限量兑换验证。不得把未发布修改当作用户手机已安装的功能。

| 功能 | 已确认结果 | 仍需注意 |
| --- | --- | --- |
| 本地表盘导入 | GT 5 Pro 上完成过传输、应用回执和设备列表确认；同原始 ID、版本的签名导入也有成功实测 | 不保证所有 HWT、手表和固件兼容 |
| 导出表盘至本地 | 实测导出有效 HWT，文件名包含表盘名称、原始 ID、版本 | 缓存命中且没有新的处理过程时可能不触发；导出成功不代表任意设备都能导入 |
| 试用转正式安装 | 有设备报告非试用且仍保留的样本，也有稳定五分钟到期移除的样本 | **没有全面修复，不能保证永久保留，不能把 103 当正式安装成功** |
| 管理本地表盘 | 模块导入的条目可出现在新版管理页；同 ID 导入可显示原名称及封面 | 页面缓存条目与设备实际文件必须分开判断 |
| 卡卡定时兑换 | 当前商城代码、按钮和提示分支已核对；选择、时间、金额、提示分类有离线测试 | 新时间窗口和自动进入领奖页尚未完成实物开兑现场验证 |

任何版本适配结论都应写清宿主版本、模块提交、手表型号/固件、实际操作及设备结果。一次表盘保留观察不能推广到所有表盘。

## 2. 工程入口、配置和说明文字

模块包名为 `love.nairain.huawei`，目标宿主为 `com.huawei.health`。Android 侧由 LSPosed/libxposed 加载；宿主初始化完成后读取本地配置，再安装相应功能。

| 用途 | 文件 |
| --- | --- |
| 宿主初始化与功能分发 | [`HookCoordinator.kt`](../app/src/main/java/love/nairain/huawei/hook/HookCoordinator.kt) |
| 配置键和 schema | [`SettingsKeys.kt`](../app/src/main/java/love/nairain/huawei/config/SettingsKeys.kt) |
| 默认配置和设置项 | [`SettingsCatalog.kt`](../app/src/main/java/love/nairain/huawei/config/SettingsCatalog.kt) |
| 配置读写和迁移 | [`HostConfiguration.kt`](../app/src/main/java/love/nairain/huawei/settings/HostConfiguration.kt)、[`HostStorage.kt`](../app/src/main/java/love/nairain/huawei/settings/HostStorage.kt) |
| 实验性功能设置页 | [`HostSettingsScreen.kt`](../app/src/main/java/love/nairain/huawei/settings/HostSettingsScreen.kt) |
| 宿主安全重启与任务占用 | [`HostRestarter.kt`](../app/src/main/java/love/nairain/huawei/settings/HostRestarter.kt) |

当前配置 schema 为 5。四个独立业务键如下，新开关默认关闭，不依赖界面精简总开关才生效：

| 设置 | 键 |
| --- | --- |
| 本地表盘导入 | `watchface.local_import.enabled` |
| 试用转正式安装 | `watchface.trial_promotion.enabled` |
| 导出表盘至本地 | `watchface.export.enabled` |
| 卡卡定时抢兑换 | `kaka.scheduled_redemption.enabled` |

配置保存在宿主 `noBackupFilesDir/huawei_trim/config.json`，使用原子文件写入。修改后需重启运动健康加载新配置。不要为修改显示文字而改配置键、schema、默认值或功能流程。

说明文字集中在：

- `app/src/main/res/values/host_settings_strings.xml` 与 `values-en/host_settings_strings.xml`：设置页说明，包含导入、导出、试用处理和卡卡使用方法。
- `app/src/main/res/values/watchface_strings.xml` 与英文对应文件：试用处理回执、导入准备、安装结果等提示。
- `app/src/main/res/values/strings.xml`：导出入口、选择目录和导出结果提示。

用户确认的导出名称是“导出表盘至本地”。入口位置说明应使用“表盘商店 → 我的 → 入口名称”，不要依赖“设备和设置之间”等固定排列位置。

## 3. 宿主版本约束

本地导入的精确版本契约位于 [`LocalWatchFaceTargets.kt`](../app/src/main/java/love/nairain/huawei/hook/resolver/LocalWatchFaceTargets.kt)：

| 宿主版本 | versionCode | 状态 |
| --- | --- | --- |
| 17.0.7.320 | 1700007320 | 保留既有导入契约，本轮没有设备复测 |
| 17.0.8.300 | 1700008300 | 同上 |
| 17.0.8.320 | 1700008320 | 同上 |
| 17.0.11.300 | 1700011300 | 本轮主要验证版本 |

导出、试用处理、新管理页集成和卡卡调度目前额外限制在 17.0.11.300。未知宿主版本应停止安装该功能，不能只按类名存在就认定兼容。

升级宿主时先核对实际 APK 的版本号、versionCode、方法参数/返回值、静态属性、回调对象、资源 ID 名称和页面路径。混淆类名会变化，优先维护契约解析，避免在多个功能文件散落未经验证的名称。

## 4. 本地表盘导入

### 4.1 入口与主要代码

- [`LocalWatchFaceFeature.kt`](../app/src/main/java/love/nairain/huawei/hook/feature/LocalWatchFaceFeature.kt)：版本和开关守卫、资源准备、Hook 安装。
- [`LocalWatchFaceRuntime.kt`](../app/src/main/java/love/nairain/huawei/watchface/LocalWatchFaceRuntime.kt)：选择文件、确认、任务生命周期、宿主调用、取消和反馈。
- [`NativeLocalInstallSession.kt`](../app/src/main/java/love/nairain/huawei/watchface/NativeLocalInstallSession.kt)：原生异步步骤的身份、顺序和一次性许可。
- [`LocalInstallState.kt`](../app/src/main/java/love/nairain/huawei/watchface/LocalInstallState.kt)：传输、应用、验证状态机。
- [`LocalFaceIds.kt`](../app/src/main/java/love/nairain/huawei/watchface/LocalFaceIds.kt)、[`LocalInstallIdentity.kt`](../app/src/main/java/love/nairain/huawei/watchface/LocalInstallIdentity.kt)：ID 保留及版本分配。
- [`HwtArchive.kt`](../app/src/main/java/love/nairain/huawei/watchface/HwtArchive.kt)：包格式及解包校验。

用户在“我的”页选择“导入本地表盘”，通过系统文件选择器提供一个 HWT；模块读取描述文件、核对兼容性，并展示安装确认。处理链需要区分声明安装身份、接收设备请求、传输、应用及设备列表确认，不能只看文件传输百分比。

### 4.2 原始身份与旧包

新版模块导出文件名可恢复原始 ID 和版本。导入沿用这两个值，并走宿主原生签名校验；手表已有同 ID 时会按更新覆盖，确认文案必须明确提示。

同一原始 ID、版本在一个宿主进程中再次尝试时，会提示重启，避免旧异步回调被新的同身份任务接收。不要为了绕开这个保护而静默生成另一个原始版本号。

没有可识别原始身份的包沿用既有本地 ID 分配路径。17.0.11.300 的随机本地编号范围为 `100000000–499999999`，需避开设备现有编号、持久保留记录及未释放会话。旧兼容版本使用的原生槽位规则应按源码保留，不能套用新版编号策略。

保留记录及任务目录位于宿主 `files/huawei_hook_local_faces/`。`.reserved` 记录用于避免复用，不要把它当作设备已经安装该表盘的证明。

### 4.3 正确判定与故障排查

当前导入成功判据为匹配任务的应用成功回执，以及其后刷新设备列表中的同 ID、同版本。`LocalInstallState` 本身没有把试用类型字段纳入验证；“非试用”还应结合诊断/设备状态单独核对，不能从成功 Toast 推定正式授权。

| 现象 | 排查重点 |
| --- | --- |
| 100% 后卡住 | 设备是否请求过传输、回调顺序、107 是否可归属当前任务、原生会话是否仍在等待 |
| 100007 / 100014 / 100015 | 设备签名拒绝；检查实际 ID、版本、签名响应和载荷摘要是否匹配 |
| 返回 103 但看不到表盘 | 必须读取新设备列表；缓存、旧回调或仅界面成功不能代替安装结果 |
| 同 ID 旧回调干扰 | 保留会话隔离与版本策略；不要提前释放进行中的原生任务 |
| 取消后又继续安装 | 检查传输调度、原生停止回调与 `canRelease` 条件，不能只关弹窗 |

原始 ID 导入曾出现“保留 ID 却随机换版本并走旧兼容路径”的错误组合。修正后同一原始 ID、版本经过原生签名和设备应用成功。后续不要退回这一组合。

包校验包含路径穿越、重复描述、XML DTD/外部实体、CRC、大小和兼容性检查。当前包上限 64 MiB、解包总量上限 128 MiB、条目上限 2048；修改限制前阅读实现和测试。

## 5. 导出表盘至本地

主要代码为 [`OriginalWatchFaceExport.kt`](../app/src/main/java/love/nairain/huawei/watchface/OriginalWatchFaceExport.kt) 和 [`ExportedFaceIdentity.kt`](../app/src/main/java/love/nairain/huawei/watchface/ExportedFaceIdentity.kt)。

操作顺序是先选择导出目录，再于五分钟内通过宿主正常安装或试用目标表盘。每次目录授权仅接收下一份成功处理的有效 HWT；需要再次导出时重新选择目录。没有重新下载/处理的缓存命中可能不触发。

模块在宿主正常处理已下载文件的过程中做一次同步快照，后续完整校验和 SAF 写文件放到后台，避免宿主移动或删除源文件。导出不重新调用解码方法，也不修改 HWT 的原始内容。

文件名结构为：

```text
表盘名称--watchface-trial-原ID-版本-短后缀.hwt
表盘名称--watchface-install-原ID-版本-短后缀.hwt
```

名称优先取 `title-cn`，缺失时取 `title`；非法文件名字符会清理，名称最多保留 60 个 Unicode 码点。原始身份来自宿主下载任务，不能从显示名称猜测。解析兼容系统选择器产生的重名后缀，但用户自行改名可能导致原始身份无法恢复。

`trial`、`install` 标识导出触发路径，不是对该 HWT 的永久授权或跨设备兼容承诺。导出和重新导入是两个独立结果，需分别验证。

## 6. 管理本地表盘

[`LocalWatchFaceManagement.kt`](../app/src/main/java/love/nairain/huawei/watchface/LocalWatchFaceManagement.kt) 适配新版管理页的数据转换。只装饰设备报告存在、且 ID 由本模块保留的记录；云端没有商品资料时补本地名称和可用预览。不会凭 `.reserved` 文件生成不存在的设备表盘，也不替换原生应用/删除流程。

当前管理页与旧表盘商店使用不同页面及数据链。查询不到连接设备时，宿主代码存在从本地缓存恢复列表的路径。维护和测试时必须区分：

1. 手机列表仍显示一个条目。
2. 设备新列表是否确实含该 ID、版本。
3. 设备试用标记与当前选中状态。
4. 再次点应用是直接切换，还是重新下载/传输。

手表端手动删除后手机仍显示，不能单凭页面确认文件仍在；手机能再次应用，也必须结合是否发生传输判断。

## 7. 试用转正式安装：已知不可靠，不能视为完成

代码位于 [`TrialWatchFacePromotion.kt`](../app/src/main/java/love/nairain/huawei/hook/feature/TrialWatchFacePromotion.kt)、[`TrialPromotionSession.kt`](../app/src/main/java/love/nairain/huawei/watchface/TrialPromotionSession.kt)。诊断位于 [`TrialWatchFaceDiagnostics.kt`](../app/src/main/java/love/nairain/huawei/hook/feature/TrialWatchFaceDiagnostics.kt)。

当前仍保留历史实验性兼容处理，未证明能可靠建立设备正式状态。迁移新宿主时应审查这条路径，不能因为旧版个别样本保留就复制成功假设。正式安装必须保留有效授权与签名校验；不应伪造签名内容或授权状态。

### 已排查的情况

- 旧 Hook 与 14 版宿主的完成处理，与 17 版新增的签名处理不能直接等同。
- 过早处理曾导致前台服务未及时进入前台而崩溃；目前等待服务启动完成，解决的是崩溃时序，不能据此证明设备转正。
- 两版宿主的 103 都是通用操作成功回调；105 是接收/等待。`TrialPromotionSession.Result.SUCCESS` 当前表示匹配回执成功，不表示永久安装成功。
- 宿主会根据设备列表重新恢复试用身份。手机清理过试用记录，不代表设备试用标记也已清除。
- 同一个表盘，原始 ID 导入后可无试用标记，试用处理后仍有试用标记。失败样本出现过“回执后仍为类型 69，约 300 秒设备结束，随后 ID 从设备列表消失”的完整记录。
- 同 ID 对照曾记录导入签名内容 `status=1`、试用处理签名内容 `status=2`，两者接口业务码均为 0。该字段的官方业务枚举尚未确认，不得把 1/2 直接当作可本地替换的开关。
- 有些其他样本确实在设备列表中保留且没有试用标记，因此也不能一概把所有保留结果解释成手机缓存。
- 用户报告关闭页面试用倒计时浮层后有保留现象，但尚未完成严格的同表盘对照。关闭浮层、页面无“试用”文字均不等于设备已正式授权。

设备 `fromDevice=true` 只说明结束事件来自设备上报，不单独证明由哪一端最先触发，也不能排除手动删除。应结合用户操作时间、新设备列表和实际可用性分析。

### 只读诊断

开启任一表盘功能后，在宿主 `noBackupFilesDir/huawei_trim/watchface-diagnostics.log` 保存诊断，轮换为两份、每份最多 64 KiB。不记录签名正文、账号、设备标识或完整哈希。

试用诊断在原生回调清理签名缓存前读取结果摘要；在原生设备列表更新后记录存在性、版本匹配、类型、试用标记及当前选中状态。最多跟踪八个任务，重复状态不重复刷屏；没有新状态行不等于没有发生刷新。

读取设备列表的方法是私有方法，反射前必须设置可访问。3.0 的这处遗漏曾导致 `IllegalAccessException`，3.1 已修正并实际采样成功。诊断 Hook 失败不能阻断宿主原有回调。

## 8. 卡卡商城源码核对结果

宿主入口为 `com.huawei.pluginachievement.ui.AchieveKaKaActivity`，商城是下载的小程序 `com.huawei.health.h5.kaka`，页面路由为 `#/mall`。本轮从手机读取的小程序版本为 **1.0.18**。网页小程序可独立更新，不能只凭 APK 版本相同就假设页面契约不变。

商城网页使用 `startTime` 与手机 `Date.now()` 比较，倒计时显示每秒更新。会员资格响应中出现过 `nowTime`，已确认用途是会员有效性判断；模块目前没有把它接入服务端时钟校准，也没有修改手机系统时间。不要将“读取页面时间”宣传为已验证的服务器毫秒同步。

网页确认及结果对话框通过原生 `DialogApi` 显示，通用提示还可能是 Toast。固定按钮位置不能代表固定操作。

| 提示/分支 | 含义和处理 |
| --- | --- |
| 使用 N 卡卡兑换 / 确认兑换 | 仅在选定商品、金额、余额及当前页面授权均匹配时提交 |
| 活动未开始（12030023） | 关闭已识别提示；仅在新尝试窗口尚未结束时重新检查 |
| 兑换失败，请重试（12030004） | 明确失败后可在窗口内重新检查，不并发提交 |
| 请求处理中（12030003） | 等待结果，不再次提交；结果超时停止并让用户核查 |
| 礼品数量不足（12030018） | 停止，不再尝试 |
| 已下架/已结束/已过期（12030017、12030022、40008） | 停止 |
| 礼品/个人/每日参与次数上限（12030019、12030020、12030024） | 停止 |
| 卡卡余额不足（50002） | 停止；“领取更多卡卡”可能跳转，不能当关闭按钮盲点 |
| 操作频繁（1110） | 停止，不绕过限流 |
| 会员资格、输入错误、未知提示 | 停止交给用户处理，不自动确认购买会员等其他操作 |
| 实物兑换成功 | 停止抢兑；严格匹配选定商品后可自动点“立即领奖”打开领奖页面 |
| 优惠券兑换成功 | 停止；“复制券码并使用”“立即使用”交给用户操作 |

实物成功弹窗右按钮会进入领奖/收货信息页面，不是简单关闭；模块不填写或提交收货信息。成功提示、普通确定提示和交易确认即使按钮位置相同，也必须按内容与控件区分。

## 9. 卡卡定时兑换实现与时序

| 用途 | 文件 |
| --- | --- |
| 生命周期、选商品、调度、原生弹窗和结果等待 | [`KakaRedemption.kt`](../app/src/main/java/love/nairain/huawei/kaka/KakaRedemption.kt) |
| 商城 DOM、只读商品模型和页面确认凭据 | [`KakaMallPage.kt`](../app/src/main/java/love/nairain/huawei/kaka/KakaMallPage.kt) |
| 时间窗口、提示分类、指定实物领奖匹配 | [`KakaRedemptionPolicy.kt`](../app/src/main/java/love/nairain/huawei/kaka/KakaRedemptionPolicy.kt) |

使用入口为“我的卡卡”顶部标题长按；在模块弹窗中选择商品并明确开始等待，再次长按可取消。只在目标页面前台运行，离开 Activity 会取消。任务结束恢复原有保持亮屏设置。

### 当前时间参数

- 新尝试窗口：预计开兑前 **500 ms** 到预计开兑后 **100 ms**。
- 窗口内本地检查间隔：**10 ms**。用户后续改为按窗口控制，不再沿用早先“最多十次”的数量要求。
- 该窗口约 600 ms，理论约 60 个检查间隔；Android 调度、WebView 回调、页面渲染和网络都会增加延迟，不能保证精确十毫秒执行，更不能宣称实际发出或完成六十次兑换。
- 已开始的一轮可另等确认框最多 2.5 秒、结果最多 5 秒；100 ms 截止限制的是**发起新一轮**，不是强制丢弃已经提交的结果。
- 页面时间来自已渲染商品的只读模型，调度使用 `SystemClock.elapsedRealtime`。页面时间明显变化、无法识别精确时间或出现歧义时停止。

商品匹配需同时核对名称和价格，重复匹配拒绝执行。毫秒时间从 Vue 商品组件既有 `data` 的 `name/currentPrice/startTime/endTime/progress` 等字段读取，**不修改网页模型、不直接调用后台兑换接口或跳过商城开兑条件**。模型不可用时允许展示兼容解析结果，但不会据此启动严格毫秒窗口任务。

页面由每秒刷新决定按钮何时变为可兑，模块仍尊重实际渲染且可用的“立即兑换”按钮。因此严格的开兑后 100 ms 窗口可能在按钮尚未刷新前结束，这是当前明确限制；需要真实现场验证，不得通过修改页面时间或状态来伪装开放。

### 确认与重试

每轮打开商品确认时，页面建立短期凭据；在自动确认前再次核对商品、金额、页面来源和用户是否介入。原生弹窗必须属于当前 Activity；只识别已核实的按钮文案，不使用固定像素位置。

同一时刻只有一轮确认/结果等待。异步回调绑定任务代次，旧回调不能启动新任务。只有源码确认的“活动未开始”或“兑换失败，请重试”等明确失败，且当前仍在新尝试窗口内，才重新检查。没有结果、网络异常、请求处理中均不能当作明确失败重复提交。

成功后先停止所有抢兑回调。若标题为“兑换成功”、内容完整匹配本次选定的实物商品、按钮确为“立即领奖”，才自动打开领奖页。其他商品的成功弹窗、优惠券使用按钮及未知对话框均不会被当作该实物领奖按钮点击。

不要用“余额只够一次”替代交易结果判断。余额和商品价格可能变化，任务每轮及确认前都需核对。不会在真实商品上为了测试主动消耗卡卡。

## 10. 界面精简和后台服务功能

界面设置由 `SettingsCatalog`、`SettingsKeys`、`HookCoordinator`、`scan/` 下的扫描/缓存与各 `hook/feature/` 页面功能共同管理。新增界面精简项应维护配置默认值、写入归一化、扫描定位及对应测试，不能把业务开关混入某个页面隐藏项。

后台服务配置入口和预设位于 [`ServicePresets.kt`](../app/src/main/java/love/nairain/huawei/config/ServicePresets.kt)、`ServiceBlockFeature` 和设置页。屏蔽设备核心服务可能影响蓝牙、表盘安装及试用；表盘流程中的服务冲突检查应保留。仅改说明文字时不改任何服务预设或开关。

## 11. 检查和回归

使用 Java 21 和仓库 Gradle Wrapper；Android SDK/构建工具版本按构建脚本和 CI 安装。一般检查：

```bash
./gradlew testDebugUnitTest lintDebug assembleRelease
node app/src/test/fixtures/kaka_dom_test.cjs app/src/main/java/love/nairain/huawei/kaka/KakaMallPage.kt
```

Windows 使用 `gradlew.bat`。本地工具安装位置因机器不同，不要将某台电脑的绝对路径或凭据写入仓库。

重点测试包括 `LocalWatchFaceTest`、`NativeLocalInstallSessionTest`、`WatchFaceExportTest`、`LocalSignatureEvidenceTest`、`TrialPromotionSessionTest`、`BoundedDiagnosticLogTest` 和 `KakaRedemptionPolicyTest`。

新增卡卡 DOM fixture 检查精确商品时间读取、不开早、价格隔离、重复商品、用户取消、缺少模型、售罄及确认前重新核对。提示策略测试区分同位置按钮的不同行为，并验证只自动打开选定实物的领奖页。它们不连接服务器，也不能代替真实 WebView 和活动开兑回归。

设备回归顺序建议：

1. 记录模块提交、宿主 APK 版本和小程序版本；确认开关与重启生效。
2. 先读取页面和弹窗结构，验证控件/模型契约，不提交真实兑换。
3. 表盘导出检查有效 HWT、名称、ID、版本和原始内容；导入检查应用回执后的新设备列表。
4. 试用测试完整记录即时设备类型、原试用到期后的列表及实际可用性；同时记录所有手动关闭、切换、删除操作。
5. 卡卡真实兑换由用户明确选择商品和价格后进行；检查活动未开始、处理中、失败、售罄、余额不足、限流、成功和领奖跳转，不能用盲点位置代替结果。
6. 验证取消、离开页面、切后台、未知弹窗、旧回调和不支持版本都会停止。

## 12. GitHub 构建、签名和发布

工作流位于 `.github/workflows/`。Build 在推送 main 时执行单元测试、lint、Release 编译、签名与证书校验，再按现有发布任务生成版本化 Release。开发分支手动触发 Build 可生成签名 APK，不会自动发布正式版本。

仓库 Secrets 名称为 `KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`。公开证书指纹在 `.github/signing-cert.sha256`；不能更换签名来绕过构建问题，也不能输出私钥、密码或 GitHub token。

发布前同时递增 `versionCode` 和 `versionName`。不要重新利用已发布的 `v3.1` 标签：现有工作流发现同名 Release 时会保留它，不覆盖旧 APK。标签触发的 Release 工作流与 main 的构建发布规则也需一并检查。

合并前确认工作区只包含本次授权修改，检查 CI 构建的提交 SHA、APK 包名/版本、签名证书，以及发布标签目标。APK 编译成功不代表业务实机验证成功。没有用户要求时，不顺带安装手机、调整开关、执行兑换或改其他功能。

不得提交运动健康完整 APK、反编译的第三方源码/小程序包、用户 HWT、私人日志、手机 IP/序列号、账号或令牌。交接文档保留必要的版本和行为结论即可。

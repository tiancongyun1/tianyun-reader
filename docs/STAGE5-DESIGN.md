# 天云书房 · 迭代 4 设计定稿（多音色 / 场景背景音 / 端侧 LLM）

> 日期：2026-12-04
> 遵循：DESIGN.md 第七章七步闭环
> 决策来源：用户 2026-12-04 拍板（模型 Qwen3-1.7B / 音色 AIShell3 / 音效 CC0 精简包）

---

## 0. 先说边界（两条已明确划线，写进文档防止后续反复）

### 0.1 内置盗版站爬虫 + 隐藏 WebView 拿 token —— 不做

用户提出「分级抓取：纯 HTTP 优先，失败后临时起隐藏 WebView 跑 JS 拿 token，并加安全紧箍咒（不 addJavascriptInterface / 拦外部资源 / 用完 destroy）」。

**判断**：这套安全实践本身正确，但用途是绕过站点技术保护措施（token 墙）。一旦内置针对特定盗版站的域名清单 + 爬虫规则 + 反防护逻辑，App 性质从「中立工具」变为「盗版分发工具」。APK 在公开仓库，「个人自用不外传」技术上无法保证。Legado / Mihon 能长期存活正因为只做引擎不内置源。

**结论**：不做。中立能力继续增强（书城书源导入 / 多源 failover / 自定义请求头 / 编码检测 / 限速都在了）。本轮不碰这条。

### 0.2 防病毒面 —— 已确认安全

书源解析走纯文本 + CSS/JSONPath 子集，**不执行 JS**；书城下载做魔数 + 大小校验，不落地可执行文件；`.litertlm` / `.onnx` 模型下载做 SHA-256 校验。没有恶意代码执行面。

---

## 1. 案例调研（每个模块 ≥3 开源 + ≥2 主流平台，全部联网核实）

### 1.1 端侧 LLM 阅读助手

| 案例 | 核实到的做法 | 吸收 / 不吸收 |
|---|---|---|
| **樱读 Sakura Read** v2.3.0 | LiteRT-LM 0.20 端侧推理，模型按需下载不进 APK，默认 Qwen3 系列，可切云端 OpenAI 接口 | ✅ 吸收：LiteRT-LM 引擎 / 模型不进包 / 按需下载 |
| **ColorTxt 3.0** (ssnangua/ColorTxt) | 本地 TXT 阅读器 + AI 阅读助手 + 角色卡多音色 + 词典 + 向量 RAG；对话模型与向量模型分离，本地 LM Studio/Ollama OpenAI 兼容接口 | ✅ 吸收：本地词典兜底生词解释 / 角色卡音色映射 / 对话与检索分离思路（本轮不做 RAG，理由见下） |
| **ReadAny** (codedogQBY/ReadAny, 2.1k★) | 本地优先 + AI 原生，SQLite 存书与笔记，embedding 可完全离线；选中段落即时解释、摘要技能 | ✅ 吸收：选中文本即时解释的交互 / 阅读上下文感知 |
| **anx-reader** (anxcye/anx-reader, 9.3k★) | Flutter 跨端，AI 助手做章节摘要、段落翻译、生词解释、思维导图；笔记导出 TXT/MD/CSV | ✅ 吸收：章节摘要作为独立功能 / 结果可复制导出 |
| **微信读书 / 起点读书**（主流平台） | 长按选词→释义卡片；章末「本章要点」；AI 问书入口 | ✅ 吸收：长按释义卡片交互 / 摘要放章末不打断阅读 |
| **番茄免费小说**（主流平台） | AI 功能以「不打扰阅读」为前提，默认收起 | ✅ 吸收：AI 助手默认关闭，用户主动才加载模型（1.75GB 不能偷偷下） |

**不吸收及理由**：
- ❌ 全文 RAG 向量检索（ColorTxt/ReadAny）：需要额外向量模型 + 全文索引，手机端建索引耗时长、占空间，与「1.75GB 模型已很重」冲突。本轮只做「当前章节」范围的摘要/解释，不做跨书检索。
- ❌ 云端 OpenAI 接口切换（樱读/ColorTxt）：用户明确要「断网完全离线、隐私绝对安全」，不做云端通道。
- ❌ 大模型做角色识别：0.6B~1.7B 中端机 5~21 tok/s，几万字章节要算几分钟，TTS 切音色等不起。现有引号对白规则已覆盖，继续用规则，模型只做摘要/释义。

### 1.2 多说话人语音包

| 案例 | 核实到的做法 | 吸收 / 不吸收 |
|---|---|---|
| **樱读 Sakura Read** | 语音包按需下载，内置基础音色，其余 174 人音色包独立下载 | ✅ 吸收：按需下载架构 / 基础音色保底 / 音色试听 |
| **sherpa-onnx 官方** (k2-fsa/sherpa-onnx) | 提供 `vits-icefall-zh-aishell3`（已实测：30.1MB 压缩包，解包 model.onnx 29MB + lexicon 2MB + date/number/phone.fst + speakers.txt 共 **174 个说话人 SSB0005~SSB1956**）；`OfflineTts.generate(text, sid, speed)` 第二个参数就是 speaker id | ✅ 吸收：AIShell3 多说话人模型 / sid 直切 / 复用现有 VITS 配置 |
| **妙幕 local-engines** (smartsub.linxiaodong.com) | Kokoro 103 音色 / VITS AIShell3 174 说话人，中文首选 AIShell3；试听后再批量 | ✅ 吸收：中文选 AIShell3 / 试听后再应用 |
| **dsh-voice-mode** | 本地 VITS 5 说话人 + Kokoro 103 音色，音色面板下拉+步进切换，逐行换音色 | ✅ 吸收：音色步进切换 UI / 逐段可换音色 |
| **微信读书 / 起点听书**（主流平台） | 旁白与角色不同音色，角色列表可试听 | ✅ 吸收：角色-音色映射列表 + 试听 |
| **喜马拉雅 AI 朗读**（主流平台） | 多音色选择 + 音色试听句固定 | ✅ 吸收：固定试听句（同句对比才听得出差别） |

**不吸收及理由**：
- ❌ Kokoro 103 音色同时打包（用户已选 AIShell3）：两个模型并存多占 140MB 下载，且 Kokoro 中英混读优势在本项目（纯中文小说）用不上。留作后续可选项。
- ❌ 调 pitch/rate 伪造音色（上一轮已收回）：sherpa-onnx Piper VITS 的 generate 不暴露 pitch，调出来是假的，违反「不做假功能」铁律。
- ❌ 声音克隆（ZipVoice / XTTS）：需用户录参考音 + 更大模型，超出本轮范围。

### 1.3 场景背景音

| 案例 | 核实到的做法 | 吸收 / 不吸收 |
|---|---|---|
| **FXMint / Kenney CC0 音效库** | Kenney Interface/Impact Sounds、sparklinlabs CC0 包（`western-fps-2d/sounds/*.ogg`，gun-1~5 / machinegun / explosion / desert-ambience，raw.githubusercontent 直链可用，CC0 无需署名） | ✅ 吸收：只用 CC0 源 / CI 下载不入仓库 / 来源登记 |
| **Audible / 喜马拉雅 沉浸式播放** | 环境音叠在朗读下，朗读时自动压低（ducking），停读时恢复 | ✅ 吸收：ducking 混音 / 独立音量控制 |
| **微信读书 听书** | 白噪音/环境音作为独立开关，不默认开 | ✅ 吸收：默认关闭，用户主动开 |
| **Legado 阅读3.0** | 朗读可加背景音乐，音量独立设置 | ✅ 吸收：背景音与朗读音量分离 |
| **静读天下 / 掌阅**（主流平台） | 场景音效按书自动匹配（靠关键词或分类） | ✅ 吸收：关键词自动识别场景 |
| **KOReader**（开源阅读器） | 音效淡入淡出，避免突变 | ✅ 吸收：淡入淡出 300ms |

**不吸收及理由**：
- ❌ 真·AI 音效生成（ElevenLabs Stable Audio）：需联网 + 付费，违反离线铁律。
- ❌ 内置大量音效（几十 MB 全打进 APK）：改为精简 CC0 包按需下载，守 APK ≤120MB 红线。
- ❌ 语义理解识别场景（用 LLM 判断场景）：1.75GB 模型常驻只为判断"枪战/菜市场"太浪费，用关键词规则，快且零成本；误判（"枪打出头鸟"触发枪声）接受，提供手动关闭。

---

## 2. 技术路径定稿（全部实测核实，非估算）

### 2.1 多说话人（M10）— 已验证可行，低风险

- 模型：`vits-icefall-zh-aishell3.tar.bz2`（30.1MB）← `https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-icefall-zh-aishell3.tar.bz2`
- 解包结构（实测）：`model.onnx` 29MB / `tokens.txt` / `lexicon.txt` 2MB / `date.fst` / `number.fst` / `phone.fst` / `new_heteronym.fst` / `speakers.txt`（174 行）
- 引擎：`OfflineTtsConfig` 里 `OfflineTtsVitsModelConfig` 与现有 piper 模型完全同构，直接复用；`engine.generate(text, sid, speed)` 传 sid 即切说话人
- 下载到 `filesDir/tts/aishell3`，不进 APK；SHA-256 校验
- 音色映射：174 个 SSBxxxx ID 无语义标签（不是"老人/小孩"），设计成「角色卡」——用户在设置里试听固定句，给 speaker ID 起名字（如"壮汉"），存 SharedPreferences；听书时对白按角色卡分配 sid
- 基础音色（超文/小雅）保留，不下载大包也能听

### 2.2 场景背景音（M11）— 已验证可行，低风险

- 音效源（CC0，CI 下载 raw 直链，实测可用）：
  - 枪战：`western-fps-2d/sounds/gun-1.ogg` ~ `gun-5.ogg`、`machinegun.wav`
  - 爆炸/战场：`explosion-1~3.ogg`、`desert-ambience.ogg`
  - 菜市场/日常：Kenney `kenney_impactsounds`（待 CI 阶段确认具体文件，缺失则降级为雨声/环境音，不阻断构建）
- 打包：assets/ambience/ 精简包（目标 <5MB），首次启动释放到 filesDir
- 播放：`SoundPool` 或 `MediaPlayer` 循环 + 独立音量；TTS 说话时 `setVolume` 压到 20%（ducking），句间恢复
- 场景识别：`SpeechText` 切句后关键词表匹配（枪/子弹/战场/爆炸→枪战；菜/摊/吆喝/市场→菜市场；雨/下雨→雨声），连续 N 句命中才切换，避免误触发
- 默认关闭，听书面板加开关 + 音量滑条

### 2.3 端侧 LLM（M12）— 高风险，单独迭代交付

**必须解决的兼容性坑（实测 POM）**：
- LiteRT-LM 所有版本依赖 Kotlin 2.2.21+ metadata（0.9.0~0.16.x 都是 2.2.21，0.17+ 升到 2.4.x）
- 项目现状：Kotlin 2.0.21 + AGP 8.7.3 + Gradle 8.9
- 直接加依赖会编译失败。**方案：升 Kotlin 到 2.2.21，AGP 8.7.3 保持（兼容），Gradle 8.9 保持**
- 引擎依赖：`com.google.ai.edge.litertlm:litertlm-android:0.16.1`（9.6MB AAR，CPU backend 无需 manifest 额外声明）
- 模型：`litert-community/Qwen3-1.7B` 的 `Qwen3_1.7B.litertlm`，**1,754,890,240 字节 = 1.63GB**（HTTP Range 实测），按需下载到 filesDir，SHA-256 校验
- API：`Engine(EngineConfig(modelPath=...)).initialize()` → `createConversation()` → `sendMessageAsync()`；引擎初始化可 10 秒，必须后台线程；Engine/Conversation 只能 close 一次；单一单线程 executor 持有
- 内存：1.7B Q8 约 1.8~2.6GB 峰值，用户小米机需实测；与 TTS 同时跑要测
- 功能范围：
  - 生词长按解释：先查本地词典数据（Android 无内置词典 API，用精简词条表/用户自导入），未命中才问模型，回答标注「AI 生成·仅供参考」
  - 章节摘要：章末按钮触发，截取本章前 3000 字，后台生成，结果可复制
  - 角色识别：**不用模型**，继续用引号规则
- 默认不下载模型：设置页提供「下载 AI 模型（1.63GB）」显式入口 + WiFi 提示 + 进度 + 取消

**交付拆分（关键决策）**：
- 迭代 4a：M10 + M11（不动 Kotlin 版本，低风险，先出 APK）
- 迭代 4b：M12（升 Kotlin 2.2.21 + LiteRT-LM + 1.63GB 模型下载器，单独构建验证，失败不拖垮 4a）

---

## 3. 验收清单

### 迭代 4a
- [ ] 听书设置里能打开「音色库」，显示 AIShell3 未下载 → 点下载 → 进度 → 完成
- [ ] 下载后音色列表显示 174 个 speaker，能试听固定句
- [ ] 能给 speaker 起角色名（如"壮汉"），对白切到该音色
- [ ] 不下载大包时，基础音色（超文/小雅）照常朗读
- [ ] 听书面板有「背景音」开关 + 音量，开启后枪战段落有枪声
- [ ] TTS 说话时背景音自动压低，停读恢复
- [ ] 背景音可关闭，关闭后无声音
- [ ] APK 体积仍 ≤120MB

### 迭代 4b
- [ ] 设置页有「下载 AI 模型（1.63GB）」，下载中可取消，校验失败可重下
- [ ] 阅读页长按生词 → 弹出解释卡片（本地词库命中秒出，未命中走 AI 并标注）
- [ ] 章末「本章摘要」按钮 → 后台生成 → 显示结果，可复制
- [ ] 全程离线可完成（断网测试）
- [ ] 与 TTS 同时运行不崩、不 OOM
- [ ] Kotlin 升级后原有功能回归（书架/书城/漫画/听书）

---

## 4. 风险登记

| 风险 | 概率 | 对策 |
|---|---|---|
| AIShell3 在个别 armeabi-v7a 上推理慢 | 中 | 主推 arm64；v7a 保留基础音色 |
| 音效 CC0 源部分文件 CI 拉不到 | 中 | 逐个 curl 校验，缺失场景降级，不阻断构建 |
| Kotlin 2.0→2.2 升级引发现有代码编译错误 | 中 | 4b 单独构建，失败单独修，不影响 4a APK |
| 1.63GB 模型下载占用用户流量/空间 | 高 | 显式入口 + WiFi 提示 + 进度 + 可取消 + 不默认下载 |
| LLM 与 TTS 内存叠加 OOM | 中 | 不并发：听书时暂停 LLM 推理，反之亦然 |
| 小模型古文释义幻觉 | 高 | 本地词库优先；AI 结果标注「仅供参考」 |

---

## 5. 迭代 4a 补遗：AISHELL-3 说话人语义标签（12-04 追加）

### 5.1 案例调研（≥3 开源 + ≥2 主流平台）

| 案例 | 学到的点 | 吸收情况 |
|---|---|---|
| AISHELL-3 官方论文（Interspeech 2021） | 218 说话人自带 gender / age group / native accent 标注，论文 Table 2 给出分布 | ✅ 吸收：标签直接源自官方标注 |
| WThirteen/asr_AISHELL-3 `spk-info.txt` | 元数据文件格式 `SSB编号 \t 年龄段 \t 性别 \t 口音` | ✅ 吸收：原文件随包放进 assets |
| ZehuaKcrissLi/GTR-Voice、zhangbo2008/latest_tts | 两份独立仓库的 `spk-info.txt` 与上一份逐字节一致，交叉验证可信 | ✅ 吸收：三源一致性作为数据可信依据 |
| sherpa-onnx AIShell3 语音包 `speakers.txt` | 174 个 SSB 编号（官方 train 划分），与元数据 100% 匹配 | ✅ 吸收：sid 顺序即标签顺序 |
| 喜马拉雅 / 微信读书音色选择 | 音色按语义标签分组展示，不用裸编号 | ✅ 吸收：列表显示「青年女声·北方」+ 性别/年龄筛选 |
| 起点读书角色配音 | 按角色分配不同音色 | ✅ 吸收：一键分配旁白（成年女声）/ 对白（青年男声） |

**不吸收**：把「霸道总裁 / 萝莉」当成精确音色标签写死。理由：官方只有年龄/性别/口音三类客观属性，主观角色感无法由元数据推出，写死就是假标注。改为 `roleHint` 显示「少女/师妹」这类**建议名**并明确提示需试听确认。

### 5.2 用户所给数据的事实校正（重要）

| 用户说法 | 实测事实 | 依据 |
|---|---|---|
| 「A: 41岁（中老年）」 | **A 是 <14 岁（少年）**；D 才是 >41 岁（中老年） | spk-info.txt 文件头注释 + 论文 Table 2 |
| 「SSB0003 女 / 41岁 / 北方 → 中老年男声」 | SSB0003 不在本语音包；且「女→男声」自相矛盾 | 174 个编号中无 SSB0001/0002/0003 |
| 「女 / 41岁 → 老爷爷 / 长老」 | 性别矛盾；41 岁以上 7 人需按实际 gender 分配 | 交叉统计：D 组 7 人 |
| 「218 人里提取出 174 位」 | 是官方 **174 训练 + 44 测试**划分，模型只含 train 174 | 论文实验设置 |

**本包 174 人实测分布**：年龄段 A 1 / B 136 / C 30 / D 7；性别 女 138 / 男 36；口音 北 128 / 南 44 / 其他 2。全部能在官方元数据中查到，缺失 0。

### 5.3 实现要点

- `assets/tts/spk-info.txt`：官方元数据原文件（Apache-2.0，221 行含注释），约 6KB，随 APK 分发
- `SpeakerLabels.kt`：解析元数据 → 语义标签 / 完整说明 / 角色建议 / 按性别年龄筛选 / 一键分配
- `VoiceLibraryActivity.kt`：说话人列表显示标签而非裸编号；角色行显示建议名；新增「按标签筛选」两步弹窗和「一键智能分配」
- 元数据缺失时降级为裸编号，**不影响听书主流程**

### 5.4 验收清单（补遗）
- [ ] 下载语音包后，说话人列表显示「SSB0005 · 青年女声·北方」而非裸编号
- [ ] 点「按标签筛选」选女声 + 青年，列表只剩符合条件的音色
- [ ] 点「一键智能分配」，旁白为成年女声、对白为青年男声（可试听确认）
- [ ] 角色行显示「建议：少女/师妹」等建议名，且说明需试听确认

---

## 6. 迭代 4b：离线 AI 阅读助手（12-04 落地）

### 6.1 技术校正（推翻前几轮估算，以官方实测为准）

| 先前说法 | 实测结论 | 依据 |
|---|---|---|
| Kotlin 升 2.2.21 即可 | **必须 2.4.0** | LiteRT-LM ≥0.17 的 metadata 是 2.4.0；0.16.1 虽只要 2.2，但**跑不了 Qwen3-1.7B 模型** |
| 模型 1.63GB / 1.75GB | **INT4 版 932MB**（977,184,032 字节） | HF LiteRT 官方 LFS 元数据，SHA-256 `2a72330b…c5de8` |
| Qwen3-1.7B 任何 LiteRT 版本都能跑 | **需 LiteRT-LM ≥0.18.0** | 模型 README：wi4b32 在 0.18.0 实测；GPU 路径要 0.19+（我们只用 CPU） |
| 升 Kotlin 要连带升 Gradle/AGP | **不用** | Kotlin 2.4 官方兼容表：Gradle 7.6.3–9.5.0 / AGP 8.5.2+；现有 8.9 + 8.7.3 在范围内 |
| 端侧推理"很快" | **CPU 实测 5-7 字/秒，首字 2.8-4.3 秒，峰值内存 2.5-3.2GB** | 官方 Galaxy S26 / Pixel 8a 实测表 |

**选型定稿**：Kotlin 2.4.0 + LiteRT-LM 0.18.1 + `Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm`（INT4，932MB，CPU）。
未选 INT8 版（1674MB）的原因：INT4 体积更小、CPU 反而更快、内存更低；INT8 只在 GPU 路径有优势，而 GPU 要 0.19+ 且需额外 native library。

### 6.2 案例调研（≥3 开源 + ≥2 主流平台）

| 案例 | 学到的点 | 吸收情况 |
|---|---|---|
| LiteRT-LM 官方 Kotlin API 文档 | Engine/EngineConfig/ConversationConfig/sendMessage 精确用法；ThinkingConfig 可关思考链 | ✅ 全部吸收，且关掉 thinking（否则答案混入推理过程） |
| Google AI Edge Gallery | 模型不进 APK、按需下载、模型管理器 | ✅ 吸收：显式下载入口 + 进度 + 取消 + 校验 + 可删 |
| 樱读 LiteRT-LM 集成 | 模型按需下载、云端可选用 | ⚠️ 吸收离线部分；**不吸收云端接口**（用户要隐私绝对本地，且这会破坏断网可用） |
| Qwen3-1.7B 官方模型卡 | INT4/INT8 体积、CPU/GPU 速度、内存峰值实测 | ✅ 吸收：选 INT4、明示性能与内存风险 |
| 微信读书 / 起点 | 长按生词解释、章末摘要 | ✅ 吸收：长按给「写段评/解释生词」两个入口，不替换原功能 |

**不吸收**：用大模型做角色识别。理由延续阶段 3：引号对白规则已覆盖大多数情况，0.6B~1.7B 端侧推理几秒到几十秒，TTS 切音色等不起，且会认错。

### 6.3 实现要点

- `LlmModelStore.kt`：模型下载 932MB → 精确字节数 + SHA-256 校验 → 私有目录；可取消、失败给原因
- `LlmEngine.kt`：`Backend.CPU()`、`maxNumTokens=2048`、`ThinkingConfig(enableThinking=false)`、`maxOutputToken` 限制；每次问答新建 Conversation 防串章
- `LocalDictionary.kt`：约 200 条古文/常用生僻词人工词库，命中秒出零幻觉
- `LlmAssistant.kt`：词库优先 → 未命中才走模型；结果分别标「本地词库」/「AI 生成，仅供参考」
- `AiSheet.kt`：底部面板（下载/删除模型、内存预警、词解释、章节摘要）
- `ReaderActivity`/`ParagraphAdapter`：底栏第 5 个「✦ AI」；长按段落弹「写段评 / 解释生词」二选一

### 6.4 风险登记（更新）
| 风险 | 对策 |
|---|---|
| Kotlin 2.0→2.4 引发现有代码编译错误 | 单独构建验证；失败逐条修，不回滚功能 |
| 932MB 下载耗流量/空间 | 显式按钮 + WiFi 提示 + 进度 + 取消 + 可删；绝不后台偷跑 |
| 模型内存峰值 2.5-3.2GB | 下载前检测 availMem <3GB 弹警告；与 TTS 不并发（用户自行避免同时用） |
| 小模型古文释义幻觉 | 本地词库优先；AI 结果一律标"仅供参考" |
| 端侧 5-7 字/秒体感慢 | UI 明示"十几秒到一分钟"；限制输出 token；不假装流畅 |

### 6.5 书源扩展接口（用户 12-04 要求预留）
见 `docs/SOURCE-EXTENSION.md`：现有 `StoreSource`/`LegadoSource`/`OpdsSource`/`SearchAggregator` 已构成通用书源引擎，
规则 JSON 结构、多域名回退、自定义 Header 的扩展位写明。**不内置任何站点域名或爬虫规则**，将来转私人库后由用户自己填规则即可接入。


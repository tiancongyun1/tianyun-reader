# 书生·端砚（Intern InkStone）API 接入配置

> 本文件只记录接入方式，**不存放任何真实密钥**。密钥只放在本机环境变量或 `.env`（已被 git 忽略）。

## 1. 基本信息

| 项目 | 值 |
|---|---|
| 控制台 / 取 Key | https://discovery.intern-ai.org.cn/token-plan/home |
| Base URL（OpenAI 兼容） | `https://discovery-api.intern-ai.org.cn/v1` |
| Base URL（Anthropic / SystemOne） | `https://discovery-api.intern-ai.org.cn` |
| 协议类型 | OpenAI Chat Completions（兼容） |
| 鉴权 | `Authorization: Bearer sk-...` |
| 计费单位 | 墨点（1 墨点最多抵扣 5000 万 Token） |

注意：Base URL 末尾**不要**再加 `/`；请求路径由客户端自动拼 `/chat/completions`。

## 2. 常用模型 ID

以控制台「模型列表」和 `/v1/models` 实际返回为准，常见的有：

- `deepseek-v4.1-flash-1017`（当前会话在用，速度快）
- `deepseek-v4-pro-0813`（更强，耗墨点多）
- `deepseek-v4-flash-0731`
- `glm-5.3`
- `Atria-Dawn`、`Sage-A1.5`、`Agents-A1`
- 以 `claude` 开头的模型需走 Anthropic 协议（同域，Base URL 去掉 `/v1`）

## 3. 限额（官方页面口径，可能调整）

- 生成模型：**50 次/分钟**
- 决策模型：**200 次/分钟**
- 总 TPM：**200 万 Token/分钟**
- 所有 API Key **共享**同一账号配额，不是每个 Key 独立
- 另有 5 小时 / 7 天滚动用量限额

报错 `Channel rate limit reached for model` 表示**上游渠道**限流，不一定是账号 RPM 用完。处理方式见第 5 节。

## 4. 调用方式

### 4.1 curl

```bash
curl https://discovery-api.intern-ai.org.cn/v1/chat/completions \
  -H "Authorization: Bearer $DISCOVERY_API_KEY" \
  -H "Content-Type: application/json" \
  -d '{
    "model": "deepseek-v4.1-flash-1017",
    "messages": [{"role": "user", "content": "你好"}],
    "max_tokens": 512,
    "temperature": 0.3
  }'
```

### 4.2 Python（本项目自带脚本，零第三方依赖）

```bash
# 先设置密钥（Windows PowerShell: $env:DISCOVERY_API_KEY="sk-..."）
export DISCOVERY_API_KEY="sk-..."

python tools/call_api.py --list-models
python tools/call_api.py --model deepseek-v4.1-flash-1017 --prompt "解释一下这段代码"
python tools/call_api.py --prompt "总结" --file D:/path/to/file.txt
```

脚本内置：429 指数退避重试、`Channel rate limit` 识别、超时控制、输出限长。

### 4.3 OpenAI SDK

```python
from openai import OpenAI
client = OpenAI(base_url="https://discovery-api.intern-ai.org.cn/v1", api_key=os.environ["DISCOVERY_API_KEY"])
```

## 5. 限流应对（重点）

1. **串行调用**：不要并发打多个请求，一次只发一个，等返回再发下一个。
2. **指数退避**：遇到 429 / `Channel rate limit` 时等待 2s → 4s → 8s → 16s → 32s（带随机抖动），最多重试 6 次。
3. **压缩输入**：只发必要上下文；长文先本地切片/摘要，不要整本塞进去。
4. **控制输出**：`max_tokens` 按需给（一般 512–2048），避免无意义长回复。
5. **批量合并**：能一次问完的不要拆成多次；代码审查按文件分组，而不是每行一次请求。
6. **缓存结果**：同一问题不重复问，把结论写进本地备忘。
7. **换模型分流**：flash 类模型限额更宽松；遇到持续限流可切到其他渠道/模型。

## 6. 在 WorkBuddy 客户端配置

设置 → 模型 → 添加模型提供商 → 自定义模型 API：

- Provider ID：`duanyan`（小写字母开头）
- 显示名称：书生·端砚
- Base URL：`https://discovery-api.intern-ai.org.cn/v1`
- 协议：OpenAI Chat Completions
- API Key：`sk-...`
- 点「获取可用模型」勾选需要的模型 → 保存

## 7. 安全

- 密钥**不要**写进代码、文档、提交记录。
- `.env`、`local.properties`、`*.keystore` 已在 `.gitignore`。
- 怀疑泄露就去控制台删除该 Key 并重建。

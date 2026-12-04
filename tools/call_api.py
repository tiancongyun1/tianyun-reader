#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
书生·端砚（Intern InkStone）API 调用脚本 —— 零第三方依赖。

用法：
    set DISCOVERY_API_KEY=sk-xxx          # Windows CMD
    $env:DISCOVERY_API_KEY="sk-xxx"       # Windows PowerShell
    export DISCOVERY_API_KEY=sk-xxx       # bash

    python tools/call_api.py --list-models
    python tools/call_api.py --model deepseek-v4.1-flash-1017 --prompt "你好"
    python tools/call_api.py --prompt "总结要点" --file D:/tmp/a.txt

设计要点：
- 串行调用 + 指数退避，专门应对 429 / "Channel rate limit reached"
- 支持从 .env 读取（不会打印密钥）
- 输出限长，避免把超长回复灌进上下文
"""

import argparse
import json
import os
import random
import sys
import time
import urllib.error
import urllib.request

BASE_URL = os.environ.get(
    "DISCOVERY_BASE_URL", "https://discovery-api.intern-ai.org.cn/v1"
).rstrip("/")
DEFAULT_MODEL = os.environ.get("DISCOVERY_MODEL", "deepseek-v4.1-flash-1017")
MAX_RETRIES = 6
TIMEOUT = 120


def load_env_file(start_dir: str) -> None:
    """从当前目录向上找 .env，读取 DISCOVERY_API_KEY / DISCOVERY_MODEL。"""
    cur = os.path.abspath(start_dir)
    for _ in range(5):
        path = os.path.join(cur, ".env")
        if os.path.isfile(path):
            try:
                with open(path, "r", encoding="utf-8") as f:
                    for line in f:
                        line = line.strip()
                        if not line or line.startswith("#") or "=" not in line:
                            continue
                        k, v = line.split("=", 1)
                        k, v = k.strip(), v.strip().strip('"').strip("'")
                        if k and k not in os.environ:
                            os.environ[k] = v
            except OSError:
                pass
            return
        parent = os.path.dirname(cur)
        if parent == cur:
            return
        cur = parent


def get_key() -> str:
    key = os.environ.get("DISCOVERY_API_KEY", "").strip()
    if not key:
        sys.exit(
            "缺少 API Key。请先设置环境变量 DISCOVERY_API_KEY，"
            "或在项目根目录建 .env 写入 DISCOVERY_API_KEY=sk-xxx"
        )
    return key


def request_json(url: str, key: str, payload=None, method="GET"):
    """带退避重试的请求；对 429 和渠道限流特殊处理。"""
    data = None
    headers = {"Authorization": f"Bearer {key}", "Accept": "application/json"}
    if payload is not None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json"

    delay = 2.0
    for attempt in range(1, MAX_RETRIES + 1):
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            body = ""
            try:
                body = e.read().decode("utf-8", errors="replace")[:800]
            except Exception:
                pass
            retryable = e.code in (429, 500, 502, 503, 504) or "rate limit" in body.lower()
            if not retryable or attempt == MAX_RETRIES:
                sys.exit(f"请求失败 HTTP {e.code}\n{body}")
            wait = delay + random.uniform(0, 1.5)
            print(
                f"[限流/错误 {e.code}] 第 {attempt} 次重试，等待 {wait:.1f}s…",
                file=sys.stderr,
            )
            time.sleep(wait)
            delay = min(delay * 2, 60)
        except urllib.error.URLError as e:
            if attempt == MAX_RETRIES:
                sys.exit(f"网络错误：{e.reason}")
            wait = delay + random.uniform(0, 1.5)
            print(f"[网络错误] 第 {attempt} 次重试，等待 {wait:.1f}s…", file=sys.stderr)
            time.sleep(wait)
            delay = min(delay * 2, 60)

    sys.exit("重试次数用尽")


def list_models(key: str) -> None:
    data = request_json(f"{BASE_URL}/models", key)
    models = data.get("data", data if isinstance(data, list) else [])
    for m in models:
        print(m.get("id", m))


def chat(key: str, model: str, prompt: str, system: str, max_tokens: int, temperature: float) -> str:
    messages = []
    if system:
        messages.append({"role": "system", "content": system})
    messages.append({"role": "user", "content": prompt})
    payload = {
        "model": model,
        "messages": messages,
        "max_tokens": max_tokens,
        "temperature": temperature,
    }
    data = request_json(f"{BASE_URL}/chat/completions", key, payload, method="POST")
    try:
        return data["choices"][0]["message"]["content"]
    except (KeyError, IndexError):
        return json.dumps(data, ensure_ascii=False)[:2000]


def main() -> None:
    parser = argparse.ArgumentParser(description="书生·端砚 API 调用")
    parser.add_argument("--model", default=DEFAULT_MODEL, help="模型 ID")
    parser.add_argument("--prompt", default="", help="用户提示词")
    parser.add_argument("--system", default="", help="系统提示词")
    parser.add_argument("--file", default="", help="把文件内容附加到提示词")
    parser.add_argument("--max-tokens", type=int, default=1024)
    parser.add_argument("--temperature", type=float, default=0.3)
    parser.add_argument("--list-models", action="store_true")
    args = parser.parse_args()

    load_env_file(os.path.dirname(os.path.abspath(__file__)))
    key = get_key()

    if args.list_models:
        list_models(key)
        return

    prompt = args.prompt
    if args.file:
        try:
            with open(args.file, "r", encoding="utf-8", errors="replace") as f:
                content = f.read()
        except OSError as e:
            sys.exit(f"读文件失败：{e}")
        prompt = f"{prompt}\n\n--- 文件内容 ---\n{content}" if prompt else content
    if not prompt:
        sys.exit("请提供 --prompt 或 --file")

    print(chat(key, args.model, prompt, args.system, args.max_tokens, args.temperature))


if __name__ == "__main__":
    main()

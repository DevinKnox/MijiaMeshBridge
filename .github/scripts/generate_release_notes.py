#!/usr/bin/env python3
"""从 CHANGELOG.md 或 Git 提交历史生成中文 GitHub Release 说明"""

from __future__ import annotations

import argparse
import os
import re
import subprocess
from pathlib import Path


def run_git(args: list[str]) -> str:
    """运行 Git 子命令并按 UTF-8 返回标准输出"""
    proc = subprocess.run(
        ["git", *args],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    return proc.stdout.strip() if proc.returncode == 0 else ""


def find_previous_tag(current_tag: str) -> str:
    """查找当前标签之前的最近一个版本标签"""
    tags_raw = run_git(["tag", "--sort=-creatordate"])
    if not tags_raw:
        return ""
    for line in tags_raw.splitlines():
        candidate = line.strip()
        if candidate and candidate != current_tag:
            return candidate
    return ""


def extract_changelog_section(changelog_path: Path, tag: str) -> str:
    """从 CHANGELOG.md 中提取与当前 tag 匹配的版本段落"""
    if not changelog_path.is_file():
        return ""
    content = changelog_path.read_text(encoding="utf-8")
    normalized = tag.lstrip("vV")
    target_names = {tag, normalized, f"v{normalized}"}

    heading_pattern = re.compile(r"^##\s+\[?([^\]\s]+)\]?.*$", re.MULTILINE)
    matches = list(heading_pattern.finditer(content))
    for idx, match in enumerate(matches):
        ver = match.group(1).strip()
        if ver in target_names:
            start = match.end()
            end = matches[idx + 1].start() if idx + 1 < len(matches) else len(content)
            return content[start:end].strip()
    return ""


def categorize_commits(prev_tag: str) -> str:
    """未命中 CHANGELOG.md 时按规范提交前缀自动归类整理"""
    rev_range = f"{prev_tag}..HEAD" if prev_tag else "HEAD"
    raw = run_git(["log", rev_range, "--no-merges", "--pretty=format:%h\t%s"])

    features: list[str] = []
    changes: list[str] = []
    fixes: list[str] = []
    optimizations: list[str] = []

    opt_keywords = ("优化", "重构", "性能", "瘦身", "简化", "压缩", "提速")

    for line in raw.splitlines():
        if "\t" not in line:
            continue
        short_hash, subject = line.split("\t", 1)
        subject = subject.strip()
        lower = subject.lower()

        if lower.startswith("feat:"):
            features.append(f"- {subject[5:].strip()} ({short_hash})")
        elif lower.startswith("fix:"):
            fixes.append(f"- {subject[4:].strip()} ({short_hash})")
        elif lower.startswith(("mix:", "doc:")):
            desc = subject.split(":", 1)[1].strip()
            if any(kw in desc for kw in opt_keywords):
                optimizations.append(f"- {desc} ({short_hash})")
            else:
                changes.append(f"- {desc} ({short_hash})")
        else:
            changes.append(f"- {subject} ({short_hash})")

    sections = [
        ("主要新功能", features, "- 本版本暂无新增特性"),
        ("改动部分", changes, "- 本版本无额外行为或配置改动"),
        ("修复部分", fixes, "- 本版本无独立缺陷修复"),
        ("优化部分", optimizations, "- 本版本无额外性能优化项"),
    ]
    blocks = []
    for title, items, fallback in sections:
        body = "\n".join(items) if items else fallback
        blocks.append(f"### {title}\n\n{body}")
    return "\n\n".join(blocks)


def format_size(size_bytes: int) -> str:
    """将字节大小格式化为易读字符串"""
    mb = size_bytes / (1024 * 1024)
    return f"{mb:.2f} MB ({size_bytes:,} 字节)"


def main() -> int:
    parser = argparse.ArgumentParser(description="生成 GitHub Release 中文发布说明")
    parser.add_argument("--tag", required=True, help="发布版本标签，例如 v1.0.0")
    parser.add_argument("--apk", required=True, help="Release APK 文件路径")
    parser.add_argument("--sha256", required=True, help="Release APK SHA-256 校验值")
    parser.add_argument("--cert-sha256", default="", help="APK 签名证书 SHA-256 指纹")
    parser.add_argument("--changelog", default="CHANGELOG.md", help="CHANGELOG.md 路径")
    parser.add_argument("--repo", default="", help="GitHub 仓库 owner/name")
    parser.add_argument("--signing-mode", default="debug-fallback", help="签名模式 official 或 debug-fallback")
    parser.add_argument("--output", required=True, help="输出的 Markdown 文件路径")
    args = parser.parse_args()

    apk_path = Path(args.apk)
    apk_size = apk_path.stat().st_size if apk_path.is_file() else 0
    prev_tag = find_previous_tag(args.tag)

    release_body = extract_changelog_section(Path(args.changelog), args.tag)
    if not release_body:
        release_body = categorize_commits(prev_tag)

    signing_note = (
        "本版本已使用仓库固定 Release 证书签名，支持与同证书后续版本直接覆盖升级安装"
        if args.signing_mode == "official"
        else "本版本使用 CI 自动签发的临时证书签名，若与上一版本证书不同，请先卸载旧包后安装"
    )
    cert_row = (
        f"| 签名证书 SHA-256 | `{args.cert_sha256}` |\n"
        if args.cert_sha256.strip()
        else ""
    )

    install_section = f"""### 下载与安装

1. 在下方 Assets 下载 `{apk_path.name}` 并安装到手机
2. 打开 **LSPosed 管理器** → **模块** → 启用 **米家Mesh桥接** → 勾选作用域：**米家** (`com.xiaomi.smarthome`) 与 **小爱同学** (`com.miui.voiceassist`)
3. 强行停止「米家」与「小爱同学」后重新打开，进入模块点击 **「检查状态」** 即可自动识别设备并开始使用
4. {signing_note}"""

    verify_section = f"""### 产物校验

| 校验项 | 值 |
|---|---|
| APK 文件 | `{apk_path.name}` |
| 文件大小 | {format_size(apk_size)} |
| 包名 | `dev.devinknox.mijiameshbridge` |
| 最低系统要求 | Android 12+ (`minSdk 31` / `targetSdk 34`) |
| APK SHA-256 | `{args.sha256}` |
{cert_row}"""

    parts = [release_body.strip(), install_section, verify_section.rstrip()]
    if prev_tag and args.repo:
        compare_url = f"https://github.com/{args.repo}/compare/{prev_tag}...{args.tag}"
        parts.append(f"**完整提交记录**：{compare_url}")

    output_path = Path(args.output)
    output_path.parent.mkdir(parents=True, exist_ok=True)
    output_path.write_text("\n\n".join(parts) + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

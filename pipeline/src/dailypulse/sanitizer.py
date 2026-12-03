"""外部资讯文本清洗与防提示词注入处理。"""

from __future__ import annotations

import html
import re

# 匹配 HTML 标签与 script/style 块
_SCRIPT_STYLE_RE = re.compile(r"<(script|style)[^>]*>.*?</\1>", re.IGNORECASE | re.DOTALL)
_HTML_TAG_RE = re.compile(r"<[^>]+>")
# 不可见零宽字符与危险控制字符（保留常规换行/制表）
_CONTROL_CHAR_RE = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f\u200b-\u200f\u202a-\u202e\ufeff]")
_WHITESPACE_RE = re.compile(r"\s+")
# 检测并中和可能破坏 XML 边界分隔符的标签片段
_BOUNDARY_TAG_RE = re.compile(r"</?\s*untrusted_articles_json\s*>", re.IGNORECASE)


def sanitize_untrusted_text(text: str | None, max_chars: int = 1000) -> str:
    """清洗外部 RSS 不可信文本，防范 HTML 噪音与提示词注入边界逃逸。"""
    if not text:
        return ""

    cleaned = _SCRIPT_STYLE_RE.sub(" ", text)
    cleaned = _HTML_TAG_RE.sub(" ", cleaned)
    cleaned = html.unescape(cleaned)
    cleaned = _CONTROL_CHAR_RE.sub("", cleaned)
    # 防止在二次解码后仍出现边界标签或原始尖括号逃逸
    cleaned = _BOUNDARY_TAG_RE.sub("[filtered_tag]", cleaned)
    cleaned = cleaned.replace("<", "＜").replace(">", "＞")
    cleaned = _WHITESPACE_RE.sub(" ", cleaned).strip()

    if max_chars > 0 and len(cleaned) > max_chars:
        cleaned = cleaned[: max_chars - 1].rstrip() + "…"
    return cleaned

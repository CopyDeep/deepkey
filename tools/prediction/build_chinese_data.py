#!/usr/bin/env python3
"""Build the complete Simplified Chinese next-word prediction asset shipped with DeepKey.

Sources (all GPL-3.0 compatible):
  1. kenspc/rime-predict-zh (`src/predict-zhs.tsv`, GPL-3.0; association pairs from
     chinesecj.com ranked with rime-ice frequencies).
  2. Local `tools/rime/source/rime-ice.zip` (`cn_dicts/8105.dict.yaml`,
     `cn_dicts/base.dict.yaml`, `cn_dicts/tencent.dict.yaml`, GPL-3.0) for
     multi-character context continuations and frequency validation.
  3. Curated conversational starters, comma continuations, and high-frequency
     colloquial priors so everyday messaging feels natural out of the box.

Run from the repository root:

    python tools/prediction/build_chinese_data.py

The complete (uncapped) generated file `app/src/main/assets/prediction/zh_predict.tsv` is committed
so Android builds stay 100% offline.
"""

from __future__ import annotations

import argparse
import math
import re
import time
import urllib.request
import zipfile
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT_DIR = ROOT / "app" / "src" / "main" / "assets" / "prediction"
OUT_PATH = OUT_DIR / "zh_predict.tsv"
RIME_ICE_ZIP = ROOT / "tools" / "rime" / "source" / "rime-ice.zip"
LICENSE_PATH = (
    ROOT / "app" / "src" / "main" / "assets" / "licenses" / "rime-predict-zh-GPL-3.0.txt"
)

PREDICT_ZHS_URL = (
    "https://raw.githubusercontent.com/kenspc/rime-predict-zh/main/src/predict-zhs.tsv"
)
PREDICT_LICENSE_URL = (
    "https://raw.githubusercontent.com/kenspc/rime-predict-zh/main/LICENSE"
)

CJK_RE = re.compile(r"^[\u4e00-\u9fff]+$")

# Sentence starters shown on empty fields, after newlines, or after terminal punctuation.
STARTERS: list[str] = [
    "我", "你", "那", "在", "嗯", "现在", "哈哈", "好", "好的", "可以",
    "今天", "明天", "这", "不", "没", "对", "是", "行", "嗯嗯", "谢谢",
    "先", "要", "刚", "看", "去", "等", "如果", "因为", "但是", "怎么",
    "晚安", "早",
]

# Natural continuations shown after Chinese comma / enumeration comma / colon.
COMMA_CONTINUATIONS: list[str] = [
    "但是", "不过", "然后", "所以", "而且", "还是", "或者", "如果", "因为",
    "就是", "我", "你", "他", "这", "那", "不", "也", "就", "再", "先",
    "可以", "应该", "其实", "另外",
]

# Everyday colloquial boosts: placed ahead of formal/newsy continuations from web corpora.
COLLOQUIAL_PRIORS: dict[str, list[str]] = {
    "我": ["们", "的", "是", "在", "想", "也", "就", "要", "不", "觉得", "现在", "先", "去", "看", "说", "有"],
    "你": ["好", "们", "的", "是", "在", "要", "可以", "就", "不", "会", "说", "看", "觉得", "先", "去", "呢"],
    "他": ["们", "的", "是", "在", "说", "也", "就", "还", "不", "要", "会", "去"],
    "她": ["们", "的", "是", "在", "说", "也", "就", "还", "不", "要", "会", "去"],
    "这": ["个", "样", "些", "里", "么", "是", "次", "边", "种", "会儿", "就是", "回"],
    "那": ["个", "么", "些", "样", "里", "边", "就", "是", "好", "行", "我", "你"],
    "好": ["的", "了", "吧", "看", "吃", "像", "多", "啊", "吗", "久", "不好", "朋友"],
    "在": ["家", "这", "那", "这里", "哪", "一起", "看", "做", "线", "意", "吗", "等"],
    "没": ["有", "事", "问题", "关系", "什么", "错", "空", "办法", "想到", "人", "用", "呢"],
    "不": ["是", "要", "会", "能", "知道", "过", "好", "行", "错", "用", "太", "一样"],
    "可": ["以", "能", "是", "爱", "惜", "以吗", "以的", "怕", "怜", "靠"],
    "可以": ["的", "吗", "啊", "先", "直接", "去", "看", "用", "说", "帮", "试试", "吧"],
    "今天": ["晚上", "下午", "上午", "早上", "是", "有", "天气", "在", "去", "来", "忙", "没"],
    "明天": ["早上", "上午", "下午", "晚上", "见", "去", "有", "再说", "吧", "开始", "天气", "是"],
    "现在": ["在", "就", "是", "已经", "有", "去", "可以", "还", "没", "忙", "怎么样", "开始"],
    "晚上": ["好", "见", "去", "吃", "有空", "回来", "再说", "一起", "吧", "睡"],
    "早上": ["好", "起来", "吃", "去", "见", "有", "出发", "醒来"],
    "下午": ["好", "见", "去", "有", "回来", "再说", "茶", "一起"],
    "谢谢": ["你", "大家", "了", "您", "啦", "各位", "你们", "啊", "老师", "老板"],
    "不好": ["意思", "看", "吃", "说", "受", "了", "吗", "找", "听", "用"],
    "吃饭": ["了", "了吗", "吧", "没", "去", "呢", "啊", "时间", "睡觉"],
    "觉得": ["很", "不错", "可以", "好", "挺", "还行", "有点", "怎么样", "不太", "应该", "奇怪", "像"],
    "非常": ["好", "感谢", "开心", "喜欢", "重要", "不错", "方便", "适合", "棒", "多", "大"],
    "怎么": ["样", "办", "了", "会", "回事", "说", "做", "能", "去", "看", "买", "搞"],
    "为什么": ["会", "要", "不", "呢", "这么", "这样", "没有", "突然", "说", "是"],
    "因为": ["我", "你", "他", "这个", "现在", "最近", "没有", "有", "是", "太", "要", "想"],
    "如果": ["有", "没有", "你", "我", "可以", "需要", "不", "是", "想", "要", "觉得", "方便"],
    "但是": ["我", "你", "现在", "感觉", "好像", "还是", "没有", "有点", "如果", "也", "不", "其实"],
    "不过": ["我", "现在", "还是", "也", "应该", "还好", "确实", "可以", "没关系"],
    "然后": ["再", "就", "去", "把", "我", "你", "看看", "直接", "回", "吃"],
    "所以": ["我", "你", "就", "还是", "现在", "可以", "先", "才", "需要", "觉得"],
    "手机": ["号码", "号", "屏幕", "壳", "电池", "卡", "上", "里", "没电", "游戏"],
    "天气": ["预报", "很好", "不错", "真好", "太热", "有点冷", "变化", "情况", "晴朗", "好"],
    "去": ["哪", "看", "吃", "买", "找", "做", "吧", "了", "过", "年", "玩", "睡"],
    "来": ["了", "吗", "吧", "看", "找", "自", "到", "这里", "一起", "不及", "得及"],
    "看": ["看", "到", "见", "了", "起来", "着", "一下", "法", "电影", "手机", "不懂", "不清"],
    "想": ["要", "去", "吃", "看", "问", "起", "到", "法", "象", "不到", "睡觉", "买"],
    "要": ["不", "不要", "去", "吗", "是", "么", "求", "注意", "买", "吃", "看", "做"],
    "有": ["没有", "空", "点", "时间", "什么", "人", "个", "些", "趣", "用", "道理", "意思"],
    "是": ["的", "不是", "吗", "啊", "吧", "什么", "因为", "这样", "真的", "谁", "在"],
    "很": ["好", "多", "不错", "开心", "喜欢", "方便", "快", "大", "少", "难", "累", "忙"],
    "太": ["好了", "棒了", "多", "贵", "难", "快", "慢", "累", "远", "夸张", "厉害"],
    "哈哈": ["哈哈", "笑死", "好吧", "可以", "真的", "确实", "行", "太好了"],
    "嗯": ["嗯", "好的", "好", "行", "可以", "对", "是的", "明白", "知道了"],
    "对": ["啊", "呀", "的", "不起", "了", "吧", "吗", "面", "象", "方", "比"],
    "刚": ["刚", "才", "到", "好", "吃完", "起床", "回来", "看到", "忙完"],
    "先": ["这样", "去", "看", "等", "吃", "把", "别", "不", "说", "忙"],
    "等": ["一下", "会儿", "你", "我", "到", "下", "待", "着", "级"],
    "已经": ["好了", "到了", "开始", "结束", "发了", "买了", "吃了", "知道", "很晚", "完成"],
    "应该": ["可以", "是", "没问题", "会", "不会", "还行", "不用", "差不多", "很快"],
    "好像": ["是", "有", "没有", "不太", "可以", "已经", "有点", "在哪", "见过"],
    "最近": ["怎么样", "忙吗", "在忙", "很忙", "天气", "有点", "刚", "准备", "一直"],
    "意思": ["是", "就是", "啊", "呢", "吗", "吧"],
    "问题": ["不大", "是", "解决", "了", "吗", "在哪", "很多"],
    "时间": ["差不多", "到了", "够吗", "来不及", "安排", "比较", "挺长"],
    "周末": ["愉快", "去哪", "有空", "休息", "在家", "一起", "见", "安排", "怎么过", "假期"],
    "回复": ["我", "你", "一下", "消息", "慢了", "太慢", "了", "看看", "信息"],
    "消息": ["了", "吗", "没", "发给我", "通知", "提醒", "回复"],
    "公司": ["附近", "楼下", "加班", "开会", "里", "门口", "同事", "有事"],
    "家里": ["人", "有", "待着", "住", "附近", "的", "吗", "没"],
    "出门": ["了", "了吗", "前", "带伞", "记得", "买", "走走", "玩"],
    "回家": ["了", "了吗", "路上", "吃饭", "休息", "过年", "再说", "吧"],
    "睡觉": ["了", "了吗", "吧", "去", "前", "时间", "呀"],
    "起床": ["了", "了吗", "啦", "没", "气", "吃早饭"],
    "休息": ["一下", "吧", "会儿", "好了", "时间", "两天", "去"],
    "开心": ["就好", "啊", "死了", "吗", "一点", "的事", "呀"],
    "辛苦": ["了", "啦", "你了", "大家", "工作"],
    "抱歉": ["啊", "呀", "久等了", "来晚了", "我", "刚刚", "现在才"],
    "马上": ["就", "到", "来", "好", "去", "发给你", "开始", "回来", "弄好"],
    "差不多": ["了", "吧", "可以", "行", "就", "这样", "到了", "好了"],
    "没关系": ["的", "啊", "啦", "没事", "不用", "下次", "慢慢来"],
    "没问题": ["的", "啊", "啦", "好的", "可以", "马上", "包在我身上"],
    "好的": ["呢", "呀", "没问题", "谢谢", "那", "我", "收到", "明白"],
    "嗯嗯": ["好的", "行", "可以", "明白", "知道了", "没问题", "那"],
}

# Allowed trailing-的 continuations (all other multi-char strings ending in 的 are pruned as fragments).
ALLOWED_TRAILING_DE = frozenset({
    "好的", "真的", "是的", "我的", "你的", "他的", "她的", "它的",
    "别的", "有的", "目的", "的确", "可以的", "挺好的", "不错的",
})

# Noisy stock/company/forum suffixes that show up in news/forum dicts after common words.
NOISY_CONTINUATIONS = frozenset({
    "科技", "股份", "集团", "有限公司", "实业", "控股", "制药", "传媒", "置业",
    "本帖", "帖子", "楼主", "沙发", "灌水", "发帖", "回帖",
})

# Complete table: no artificial head/continuation caps. All cleaned source
# associations are retained; Android loads this larger asset asynchronously.
MAX_HEADS = None
MAX_PER_HEAD = None
MAX_PER_TOP_HEAD = None


def fetch_text(url: str) -> str:
    last_error: Exception | None = None
    for attempt in range(3):
        print(f"fetching {url} (attempt {attempt + 1})")
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "DeepKey/1.1"})
            with urllib.request.urlopen(req, timeout=60) as resp:
                return resp.read().decode("utf-8")
        except Exception as exc:  # noqa: BLE001
            last_error = exc
            time.sleep(2)
    raise SystemExit(f"failed to fetch {url}: {last_error}")


def load_rime_ice() -> tuple[set[str], dict[str, int], dict[str, int]]:
    if not RIME_ICE_ZIP.is_file():
        raise SystemExit(f"missing {RIME_ICE_ZIP}")

    common_chars: set[str] = set()
    base_words: dict[str, int] = {}
    tencent_words: dict[str, int] = {}

    with zipfile.ZipFile(RIME_ICE_ZIP) as zf:
        for raw in zf.open("cn_dicts/8105.dict.yaml"):
            line = raw.decode("utf-8", errors="ignore").strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split("\t")
            if parts and len(parts[0]) == 1 and CJK_RE.match(parts[0]):
                common_chars.add(parts[0])

        for entry_name, target in (
            ("cn_dicts/base.dict.yaml", base_words),
            ("cn_dicts/tencent.dict.yaml", tencent_words),
        ):
            in_body = False
            for raw in zf.open(entry_name):
                line = raw.decode("utf-8", errors="ignore").strip()
                if not in_body:
                    if line == "...":
                        in_body = True
                    continue
                if not line or line.startswith("#"):
                    continue
                parts = line.split("\t")
                word = parts[0]
                if not CJK_RE.match(word) or len(word) > 5:
                    continue
                freq = 0
                for col in parts[1:]:
                    if col.isdigit():
                        freq = int(col)
                        break
                if freq > target.get(word, 0):
                    target[word] = freq

    print(
        f"rime-ice: {len(common_chars)} chars, "
        f"{len(base_words)} base words, {len(tencent_words)} tencent words"
    )
    return common_chars, base_words, tencent_words


def build_table(
    predict_tsv: str,
    common_chars: set[str],
    base_words: dict[str, int],
    tencent_words: dict[str, int],
) -> list[tuple[str, list[str]]]:
    valid_multi = {
        w for w, f in base_words.items() if 2 <= len(w) <= 3 and f >= 400
    } | {
        w for w, f in tencent_words.items() if 2 <= len(w) <= 3 and f >= 300
    }

    def is_clean_continuation(text: str) -> bool:
        if not CJK_RE.match(text):
            return False
        if len(text) == 1:
            return text in common_chars
        if len(text) > 3:
            return False
        if text in NOISY_CONTINUATIONS:
            return False
        if text.endswith("的") and text not in ALLOWED_TRAILING_DE:
            return False
        if text.startswith("的") and len(text) > 1:
            return False
        return text in valid_multi

    scores: dict[str, dict[str, float]] = defaultdict(lambda: defaultdict(float))
    head_importance: dict[str, float] = defaultdict(float)

    # 1. rime-predict-zh single-character association table (cleaned)
    predict_count = 0
    for raw in predict_tsv.splitlines():
        parts = raw.strip().split("\t")
        if len(parts) < 2:
            continue
        head, cont = parts[0], parts[1]
        if not (CJK_RE.match(head) and len(head) <= 3 and is_clean_continuation(cont)):
            continue
        if head not in common_chars and head not in base_words:
            continue
        weight = int(parts[2]) if len(parts) >= 3 and parts[2].isdigit() else 1
        s = math.log1p(weight) * 1.15
        if s > scores[head][cont]:
            scores[head][cont] = s
        head_importance[head] += s * 0.25
        predict_count += 1
    print(f"predict-zhs accepted pairs: {predict_count}")

    # 2. rime-ice base + tencent multi-character prefix decomposition
    for source, mult, min_freq in ((base_words, 1.0, 40), (tencent_words, 1.12, 30)):
        for word, freq in source.items():
            wlen = len(word)
            if wlen < 2 or wlen > 5 or freq < min_freq:
                continue
            log_f = math.log1p(freq)
            for split in range(1, min(4, wlen)):
                head = word[:split]
                cont = word[split:]
                if split == 1:
                    if head not in common_chars:
                        continue
                else:
                    # Keep multi-char heads that are real frequent words.
                    if base_words.get(head, 0) < 200 and tencent_words.get(head, 0) < 300:
                        continue
                if not is_clean_continuation(cont):
                    continue
                len_factor = 1.0 if len(cont) <= 2 else 0.78
                s = log_f * mult * len_factor
                prev = scores[head][cont]
                # Reward agreement between multiple sources without exploding scores.
                scores[head][cont] = max(prev, s) + min(prev, s) * 0.2
                head_importance[head] += log_f * (0.45 if split >= 2 else 0.15)

    # 3. Curated colloquial priors (ensure everyday conversational ordering at top)
    for head, conts in COLLOQUIAL_PRIORS.items():
        head_importance[head] += 10_000.0
        for rank, cont in enumerate(conts):
            if not CJK_RE.match(cont):
                continue
            boost = 100.0 - rank * 1.5
            if boost > scores[head][cont]:
                scores[head][cont] = boost

    # Rank heads and retain top MAX_HEADS (always keeping all colloquial priors and common chars)
    top_heads_ranked = sorted(
        scores.keys(),
        key=lambda h: (
            h in COLLOQUIAL_PRIORS,
            len(h) == 1 and h in common_chars and head_importance[h] >= 25.0,
            head_importance[h],
        ),
        reverse=True,
    )
    selected_heads = top_heads_ranked[:MAX_HEADS]
    top_set = set(selected_heads[:600]) | set(COLLOQUIAL_PRIORS.keys())

    result: list[tuple[str, list[str]]] = []
    for head in selected_heads:
        limit = MAX_PER_TOP_HEAD if head in top_set else MAX_PER_HEAD
        ranked_conts = sorted(
            scores[head].items(),
            key=lambda item: (-item[1], len(item[0]), item[0]),
        )
        conts = [c for c, _ in ranked_conts[:limit]]
        if conts:
            result.append((head, conts))

    result.sort(key=lambda item: (len(item[0]), item[0]))
    return result


def write_output(entries: list[tuple[str, list[str]]]) -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    tmp_path = OUT_PATH.with_suffix(OUT_PATH.suffix + ".tmp")
    with tmp_path.open("w", encoding="utf-8", newline="\n") as out:
        out.write("@START\t" + "\t".join(STARTERS) + "\n")
        out.write("@COMMA\t" + "\t".join(COMMA_CONTINUATIONS) + "\n")
        for head, conts in entries:
            out.write(head + "\t" + "\t".join(conts) + "\n")
    tmp_path.replace(OUT_PATH)


def write_license(license_text: str) -> None:
    LICENSE_PATH.parent.mkdir(parents=True, exist_ok=True)
    header = (
        "Chinese Next-Word Prediction Data (rime-predict-zh + rime-ice)\n"
        "==============================================================\n\n"
        "Sources:\n"
        "  - kenspc/rime-predict-zh (src/predict-zhs.tsv, GPL-3.0):\n"
        "    https://github.com/kenspc/rime-predict-zh\n"
        "    (association pairs derived from chinesecj.com, ranked with rime-ice)\n"
        "  - iDvel/rime-ice (cn_dicts/8105, base, tencent, GPL-3.0):\n"
        "    https://github.com/iDvel/rime-ice\n\n"
        "The filtered derivative table in app/src/main/assets/prediction/zh_predict.tsv\n"
        "is distributed under the GNU General Public License v3.0 below.\n\n"
    )
    tmp_path = LICENSE_PATH.with_suffix(LICENSE_PATH.suffix + ".tmp")
    tmp_path.write_text(header + license_text.lstrip(), encoding="utf-8", newline="\n")
    tmp_path.replace(LICENSE_PATH)


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--predict-file",
        help="Optional local copy of rime-predict-zh src/predict-zhs.tsv",
    )
    parser.add_argument(
        "--license-file",
        help="Optional local copy of rime-predict-zh LICENSE",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    predict_tsv = (
        Path(args.predict_file).read_text(encoding="utf-8")
        if args.predict_file
        else fetch_text(PREDICT_ZHS_URL)
    )
    license_text = (
        Path(args.license_file).read_text(encoding="utf-8")
        if args.license_file
        else fetch_text(PREDICT_LICENSE_URL)
    )
    common_chars, base_words, tencent_words = load_rime_ice()
    entries = build_table(predict_tsv, common_chars, base_words, tencent_words)
    write_output(entries)
    write_license(license_text)

    size_kb = OUT_PATH.stat().st_size / 1024
    by_len = defaultdict(int)
    for h, _ in entries:
        by_len[len(h)] += 1
    print(f"wrote {OUT_PATH}: {len(entries)} heads ({dict(by_len)}), {size_kb:.1f} KB")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

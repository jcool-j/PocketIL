"""Keep source text, never infer whether a business is currently open."""
import re


def hours_text(value):
    if not isinstance(value, str):
        return ""
    # Discard placeholders that would otherwise block a licensed source from
    # filling an empty record. Preserve valid multiple rules and exceptions.
    text = " ".join(re.sub(r"[\u200b\u200e\u200f\ufeff]", "", value).split())
    if (len(text) > 1024 or re.search(r"[\x00-\x1f\x7f\u202a-\u202e\u2066-\u2069<>]", text)
            or text.casefold() in {"?", "-", "—", "n/a", "na", "none", "null", "unknown", "no data",
                                   "לא ידוע", "לא ידועות", "לא זמין", "אין מידע", "אין נתונים"}):
        return ""
    return text

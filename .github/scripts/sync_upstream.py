#!/usr/bin/env python3
"""Upstream synchronization and conflict-resolution helpers for BitChord for Ride Companion."""

from __future__ import annotations

import os
import re
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

FORK_REPO = "saappleg/BitChord-Ride-Companion"
FORK_RELEASES_LATEST_URL = f"https://api.github.com/repos/{FORK_REPO}/releases/latest"
FORK_APP_ID = "com.ridecompanion.bitchord"
FORK_APP_APK_PREFIX = "Ride-Companion-BitChord-"
TV_APK_PREFIX = "BitChordTV-"
FORK_LISTEN_TOGETHER_SERVER = "https://api.bitchord.kushagrasingh.in"
FORK_RELEASE_REQUEST = ".github/scripts/fork-release-request.txt"

FORK_OWNED_SCRIPTS = {
    ".github/scripts/sync_upstream.py",
    ".github/scripts/test_sync_upstream.py",
    FORK_RELEASE_REQUEST,
}

APPLY_DELTA_PATHS = {
    "app/src/main/java/com/music/bitchord/playback/PlaybackService.kt",
    "app/build.gradle.kts",
    "tv/build.gradle.kts",
}

UPDATE_CHECKER_PATH = "app/src/main/java/com/music/bitchord/data/AppUpdateChecker.kt"
SOURCES_PATH = "app/src/main/java/com/music/bitchord/ui/screens/SourcesScreen.kt"

# Review of upstream 7709344 (BitChord 1.12) against fork 46f6ef8.
# A reviewed resolution applies only to exactly these three-way blob inputs.
# Any later overlapping edits require a fresh review rather than losing changes.
REVIEWED_CONFLICTS = {
    "README.md": (
        "1a8a7e7f21c24d62c19ce74f8348cf8e22b39fbb",
        "7c128d3d4072bcf231672db2c85def7a9064a6d2",
        "28a94f03c2611711b8dc969d813ec4ac09603f8d",
    ),
    UPDATE_CHECKER_PATH: (
        "77ca2c6766e58fe8d1595f63474f51fc894056b3",
        "216cdc8b010e89d84d8a08316039d3b427483e91",
        "261a8a94c40a79b614734efe994e01de34c22b95",
    ),
    SOURCES_PATH: (
        "e76b63df35e98c6697b72b9de0e003acdda4ad64",
        "b2a34e62551a30ee24fcc206896446c6a4bbbb84",
        "6dd5a94ee950cb89bfe86d0cbc79e9dd21cf9f4e",
    ),
}


class SyncError(SystemExit):
    """Raised when upstream sync requires manual intervention."""


def git(*args: str, check: bool = True, cwd: str | Path | None = None) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", *args],
        check=check,
        cwd=cwd,
        text=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )


# ---------------------------------------------------------------------------
# Version helpers
# ---------------------------------------------------------------------------


def read_version(source: str) -> tuple[int, tuple[int, ...]]:
    code = re.search(r'extra\[\s*["\']bitchordVersionCode["\']\s*\]\s*=\s*(\d+)', source)
    name = re.search(r'extra\[\s*["\']bitchordVersionName["\']\s*\]\s*=\s*["\']([^"\']+)["\']', source)
    if not code or not name:
        raise SyncError("Could not read BitChord version code and name from build.gradle.kts")
    match = re.match(r"(\d+(?:\.\d+)+)", name.group(1).strip())
    if not match:
        raise SyncError(f"Unsupported BitChord version name: {name.group(1)}")
    return int(code.group(1)), tuple(int(part) for part in match.group(1).split("."))


def compare_versions(left: tuple[int, ...], right: tuple[int, ...]) -> bool:
    width = max(len(left), len(right))
    return (left + (0,) * (width - len(left))) > (right + (0,) * (width - len(right)))


def compute_next_version(
    fork_code: int,
    fork_parts: tuple[int, ...],
    upstream_code: int,
    upstream_parts: tuple[int, ...],
    existing_tags: set[str] | frozenset[str] = frozenset(),
) -> tuple[int, str]:
    release_parts = (
        upstream_parts
        if compare_versions(upstream_parts, fork_parts)
        else (*fork_parts[:-1], fork_parts[-1] + 1)
    )
    while f"v{'.'.join(str(part) for part in release_parts)}" in existing_tags:
        release_parts = (*release_parts[:-1], release_parts[-1] + 1)
    release_name = ".".join(str(part) for part in release_parts)
    release_code = max(fork_code, upstream_code) + 1
    return release_code, release_name


def update_build_gradle_versions(source: str, release_code: int, release_name: str) -> str:
    source, code_count = re.subn(
        r'(extra\[\s*["\']bitchordVersionCode["\']\s*\]\s*=\s*)\d+',
        rf"\g<1>{release_code}",
        source,
        count=1,
    )
    source, name_count = re.subn(
        r'(extra\[\s*["\']bitchordVersionName["\']\s*\]\s*=\s*)["\'][^"\']+["\']',
        rf'\g<1>"{release_name}"',
        source,
        count=1,
    )
    source, beta_count = re.subn(
        r'(extra\[\s*["\']bitchordBetaSuffix["\']\s*\]\s*=\s*)["\'][^"\']*["\']',
        r'\g<1>""',
        source,
        count=1,
    )
    if code_count != 1 or name_count != 1 or beta_count != 1:
        raise SyncError("Could not safely update the fork release version in build.gradle.kts")
    return source


# ---------------------------------------------------------------------------
# Kotlin lexical helpers (resilient to comments, strings, and whitespace)
# ---------------------------------------------------------------------------


def _scan_kotlin_token(text: str, index: int) -> tuple[str, int]:
    """Return (kind, next_index) for comment/string/char starting at index, else ('code', index + 1)."""
    n = len(text)
    if text.startswith("//", index):
        end = text.find("\n", index + 2)
        return ("comment", n if end == -1 else end + 1)
    if text.startswith("/*", index):
        depth = 1
        pos = index + 2
        while pos < n and depth > 0:
            if text.startswith("/*", pos):
                depth += 1
                pos += 2
            elif text.startswith("*/", pos):
                depth -= 1
                pos += 2
            else:
                pos += 1
        return ("comment", pos)
    if text.startswith('"""', index):
        pos = index + 3
        while pos < n:
            if text.startswith('"""', pos):
                pos += 3
                while pos < n and text[pos] == '"':
                    pos += 1
                return ("string", pos)
            pos += 1
        return ("string", n)
    if text[index] == '"':
        pos = index + 1
        while pos < n:
            ch = text[pos]
            if ch == "\\":
                pos += 2
            elif ch == '"':
                return ("string", pos + 1)
            elif text.startswith("${", pos):
                close = find_matching_delimiter(text, pos + 1, "{", "}")
                pos = close + 1 if close != -1 else pos + 2
            else:
                pos += 1
        return ("string", n)
    if text[index] == "'":
        pos = index + 1
        while pos < n:
            if text[pos] == "\\":
                pos += 2
            elif text[pos] == "'":
                return ("char", pos + 1)
            else:
                pos += 1
        return ("char", n)
    return ("code", index + 1)


def find_matching_delimiter(text: str, open_index: int, open_ch: str, close_ch: str) -> int:
    """Find matching closing delimiter from open_index, skipping comments and literals."""
    if open_index < 0 or open_index >= len(text) or text[open_index] != open_ch:
        return -1
    depth = 0
    pos = open_index
    n = len(text)
    while pos < n:
        ch = text[pos]
        if ch in ('"', "'") or text.startswith("//", pos) or text.startswith("/*", pos):
            _, pos = _scan_kotlin_token(text, pos)
            continue
        if ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
            if depth == 0:
                return pos
        pos += 1
    return -1


def strip_kotlin_comments(text: str) -> str:
    """Remove // and /* */ comments from Kotlin/Gradle source while preserving string literals."""
    out: list[str] = []
    pos = 0
    n = len(text)
    while pos < n:
        kind, next_pos = _scan_kotlin_token(text, pos)
        if kind == "comment":
            out.append("\n" * text[pos:next_pos].count("\n"))
        else:
            out.append(text[pos:next_pos])
        pos = next_pos
    return "".join(out)


def _find_line_start(text: str, index: int) -> int:
    prev_nl = text.rfind("\n", 0, index)
    return 0 if prev_nl == -1 else prev_nl + 1


def _find_statement_end(text: str, start: int) -> int:
    """Find the end of a Kotlin property/expression statement starting after '='."""
    n = len(text)
    pos = start
    paren_depth = 0
    brace_depth = 0
    bracket_depth = 0
    saw_token = False
    while pos < n:
        ch = text[pos]
        if ch in ('"', "'") or text.startswith("//", pos) or text.startswith("/*", pos):
            kind, pos = _scan_kotlin_token(text, pos)
            if kind != "comment":
                saw_token = True
            continue
        if ch == "(":
            paren_depth += 1
            saw_token = True
        elif ch == ")":
            paren_depth = max(0, paren_depth - 1)
        elif ch == "{":
            brace_depth += 1
            saw_token = True
        elif ch == "}":
            brace_depth = max(0, brace_depth - 1)
        elif ch == "[":
            bracket_depth += 1
            saw_token = True
        elif ch == "]":
            bracket_depth = max(0, bracket_depth - 1)
        elif ch == "\n" and paren_depth == 0 and brace_depth == 0 and bracket_depth == 0 and saw_token:
            # Check if next non-whitespace token continues the expression (binary op / dot / ?:)
            look = pos + 1
            while look < n:
                if text[look] in " \t\r\n":
                    look += 1
                elif text.startswith("//", look) or text.startswith("/*", look):
                    _, look = _scan_kotlin_token(text, look)
                else:
                    break
            if look < n and (text[look] in ".+?:|" or text.startswith("&&", look)):
                pos += 1
                continue
            return pos + 1
        elif ch not in " \t\r\n":
            saw_token = True
        pos += 1
    return n


def _is_in_comment(text: str, target_index: int) -> bool:
    pos = 0
    while pos < target_index:
        kind, next_pos = _scan_kotlin_token(text, pos)
        if kind == "comment" and pos <= target_index < next_pos:
            return True
        pos = next_pos
    return False


def _find_non_comment_match(text: str, pattern: str, start: int = 0, flags: int = 0) -> re.Match[str] | None:
    regex = re.compile(pattern, flags)
    pos = start
    while True:
        match = regex.search(text, pos)
        if not match:
            return None
        if not _is_in_comment(text, match.start()):
            return match
        pos = match.end()


def _remove_kotlin_decl(text: str, decl_pattern: str) -> tuple[str, int | None]:
    """Remove a Kotlin property or function declaration matching decl_pattern; return (new_text, first_offset)."""
    first_offset: int | None = None
    while True:
        match = _find_non_comment_match(text, decl_pattern, flags=re.M)
        if not match:
            break
        line_start = _find_line_start(text, match.start())
        # Include immediately preceding KDoc/line comments belonging exclusively to this declaration?
        # Keep existing comments intact unless we want minimal diff; removing only the declaration line(s)
        # avoids accidentally eating unrelated comments, and if a KDoc mentions removed symbols it is harmless.
        pos = match.end()
        if text[pos - 1] == "(":
            close_paren = find_matching_delimiter(text, pos - 1, "(", ")")
            if close_paren == -1:
                raise SyncError("Unbalanced parentheses in AppUpdateChecker.kt")
            pos = close_paren + 1
        # Skip optional return type `: Type` and whitespace/comments to `=` or `{`
        n = len(text)
        while pos < n:
            if text[pos] in " \t\r\n":
                pos += 1
            elif text.startswith("//", pos) or text.startswith("/*", pos):
                _, pos = _scan_kotlin_token(text, pos)
            elif text[pos] in ("=", "{"):
                break
            else:
                pos += 1
        if pos >= n:
            raise SyncError("Unexpected EOF while parsing AppUpdateChecker declaration")
        if text[pos] == "{":
            close_brace = find_matching_delimiter(text, pos, "{", "}")
            if close_brace == -1:
                raise SyncError("Unbalanced braces in AppUpdateChecker.kt")
            end = close_brace + 1
            if end < n and text[end] == "\n":
                end += 1
        else:
            # `=` expression (which may itself contain a `{ ... }` block like `runCatching { ... }`)
            end = _find_statement_end(text, pos + 1)

        if first_offset is None:
            first_offset = line_start
        text = text[:line_start] + text[end:]
    return text, first_offset


# ---------------------------------------------------------------------------
# AppUpdateChecker integration & validation
# ---------------------------------------------------------------------------


_RECENT_HELPER = (
    "    internal fun recentReleasesUrlFor(latestUrl: String): String =\n"
    '        latestUrl.trimEnd(\'/\').removeSuffix("/latest") + "?per_page=30"\n'
)

_FORK_FEED_PROPERTIES = (
    "    private val latestReleaseUrl = BuildConfig.UPDATE_LATEST_RELEASE_URL\n"
    "    private val recentReleasesUrl = recentReleasesUrlFor(latestReleaseUrl)\n"
)


def _ensure_blank_feed_guard(source: str) -> str:
    stripped = strip_kotlin_comments(source)
    if re.search(r"if\s*\(\s*latestReleaseUrl\.isBlank\(\)\s*\)\s*return@withContext", stripped):
        return source

    check_match = _find_non_comment_match(source, r"\bsuspend\s+fun\s+check\s*\(")
    if not check_match:
        raise SyncError("Could not locate suspend fun check() in AppUpdateChecker.kt")
    close_paren = find_matching_delimiter(source, check_match.end() - 1, "(", ")")
    if close_paren == -1:
        raise SyncError("Unbalanced check() signature in AppUpdateChecker.kt")

    wc_match = _find_non_comment_match(
        source,
        r"\b(?:kotlinx\.coroutines\.)?withContext\s*\(\s*Dispatchers\.IO\s*\)\s*\{",
        start=close_paren,
    )
    if not wc_match:
        raise SyncError("Could not locate withContext(Dispatchers.IO) in AppUpdateChecker.check()")

    open_brace = wc_match.end() - 1
    line_start = _find_line_start(source, wc_match.start())
    base_indent = re.match(r"[ \t]*", source[line_start:]).group(0)
    inner_indent = base_indent + "    "
    # Detect indentation on next non-empty line inside block if available
    after = source[open_brace + 1 :]
    next_line = re.search(r"\n([ \t]+)\S", after)
    if next_line:
        inner_indent = next_line.group(1)

    guard = f"\n{inner_indent}if (latestReleaseUrl.isBlank()) return@withContext"
    return source[: open_brace + 1] + guard + source[open_brace + 1 :]


def _rewrite_check_and_candidate(source: str) -> str:
    # 1) Multi-repo upstream layout: RELEASE_REPOS.map { ... candidateFrom(...) ... }
    release_repos_map = _find_non_comment_match(source, r"\bRELEASE_REPOS\s*\.map\s*\{")
    if release_repos_map:
        brace_open = release_repos_map.end() - 1
        brace_close = find_matching_delimiter(source, brace_open, "{", "}")
        if brace_close == -1:
            raise SyncError("Unbalanced RELEASE_REPOS.map block in AppUpdateChecker.kt")
        map_body = source[brace_open + 1 : brace_close]
        call_match = re.search(r"\bcandidateFrom\s*\(", map_body)
        if not call_match:
            raise SyncError("Unexpected RELEASE_REPOS.map body in AppUpdateChecker.kt")
        call_paren_open = call_match.end() - 1
        call_paren_close = find_matching_delimiter(map_body, call_paren_open, "(", ")")
        if call_paren_close == -1:
            raise SyncError("Unbalanced candidateFrom(...) call in AppUpdateChecker.kt")
        args_raw = map_body[call_paren_open + 1 : call_paren_close]
        # Replace the first argument (repo) with the single fork feed URL expression; keep remaining args.
        rest_args = args_raw.split(",", 1)[1].strip() if "," in args_raw else "isTv, abis, prefix"
        feed_expr = "if (isTv) recentReleasesUrl else latestReleaseUrl"
        replacement = f"listOf(candidateFromFeedUrl({feed_expr}, {rest_args}))"
        source = source[: release_repos_map.start()] + replacement + source[brace_close + 1 :]

        # Rewrite candidateFrom(repo: String, ...) -> candidateFromFeedUrl(feedUrl: String, ...)
        cand_fn = _find_non_comment_match(source, r"\b(?:private|internal)\s+fun\s+candidateFrom\s*\(")
        if not cand_fn:
            raise SyncError("Could not locate candidateFrom(...) in AppUpdateChecker.kt")
        sig_open = cand_fn.end() - 1
        sig_close = find_matching_delimiter(source, sig_open, "(", ")")
        if sig_close == -1:
            raise SyncError("Unbalanced candidateFrom signature in AppUpdateChecker.kt")
        params = source[sig_open + 1 : sig_close]
        param_parts = [p.strip() for p in params.split(",")]
        if not param_parts:
            raise SyncError("Unexpected empty parameter list on candidateFrom")
        first_param_name = param_parts[0].split(":", 1)[0].strip()
        param_parts[0] = "feedUrl: String"
        new_sig = f"internal fun candidateFromFeedUrl({', '.join(param_parts)})"

        # Find body end of candidateFrom to scope URL replacement cleanly
        body_probe = sig_close + 1
        n = len(source)
        while body_probe < n and source[body_probe] not in ("=", "{"):
            if source.startswith("//", body_probe) or source.startswith("/*", body_probe):
                _, body_probe = _scan_kotlin_token(source, body_probe)
            else:
                body_probe += 1
        if body_probe >= n:
            raise SyncError("Could not find body of candidateFrom in AppUpdateChecker.kt")
        if source[body_probe] == "{":
            body_end = find_matching_delimiter(source, body_probe, "{", "}") + 1
        else:
            body_end = _find_statement_end(source, body_probe + 1)

        body_slice = source[sig_close + 1 : body_end]
        url_call = _find_non_comment_match(body_slice, r"\.url\s*\(")
        if not url_call:
            raise SyncError("Could not find Request.Builder.url(...) in candidateFrom")
        url_open = url_call.end() - 1
        url_close = find_matching_delimiter(body_slice, url_open, "(", ")")
        if url_close == -1:
            raise SyncError("Unbalanced .url(...) call in candidateFrom")
        body_slice = body_slice[: url_open + 1] + "feedUrl" + body_slice[url_close:]

        # Add blank-feed early return inside candidateFromFeedUrl
        if source[body_probe] == "{":
            # Block body
            inner_open = body_slice.find("{")
            body_slice = (
                body_slice[: inner_open + 1]
                + "\n        if (feedUrl.isBlank()) return null"
                + body_slice[inner_open + 1 :]
            )
        else:
            # Expression body (`: Candidate? = runCatching { ... }.getOrNull()`)
            eq_idx = body_slice.find("=")
            expr = body_slice[eq_idx + 1 :].strip()
            body_slice = (
                body_slice[:eq_idx]
                + "{\n        if (feedUrl.isBlank()) return null\n        return "
                + expr
                + "\n    }\n"
            )

        source = source[: cand_fn.start()] + new_sig + body_slice + source[body_end:]
        # Clean up any leftover references to first_param_name if none remain, we're good.
        _ = first_param_name
        return source

    # 2) Single-URL upstream layout: .url(if (isTv) RECENT_RELEASES_URL else LATEST_RELEASE_URL)
    if _find_non_comment_match(source, r"\bRECENT_RELEASES_URL\b") and _find_non_comment_match(
        source, r"\bLATEST_RELEASE_URL\b"
    ):
        source = re.sub(r"\bRECENT_RELEASES_URL\b", "recentReleasesUrl", source)
        source = re.sub(r"\bLATEST_RELEASE_URL\b", "latestReleaseUrl", source)
        return source

    return source


def transform_update_checker(source: str) -> str:
    """Adapt an upstream AppUpdateChecker.kt to use BuildConfig.UPDATE_LATEST_RELEASE_URL."""
    try:
        validate_update_checker(source)
        return source
    except SyncError:
        pass

    updated = source
    insert_at: int | None = None

    for decl in (
        r"^[ \t]*(?:private|internal)?[ \t]*(?:const[ \t]+)?val[ \t]+RELEASE_REPOS\b",
        r"^[ \t]*(?:private|internal)?[ \t]*(?:const[ \t]+)?val[ \t]+RELEASES_URL\b",
        r"^[ \t]*(?:private|internal)?[ \t]*(?:const[ \t]+)?val[ \t]+LATEST_RELEASE_URL\b",
        r"^[ \t]*(?:private|internal)?[ \t]*(?:const[ \t]+)?val[ \t]+RECENT_RELEASES_URL\b",
        r"^[ \t]*(?:private|internal)?[ \t]*fun[ \t]+releasesUrl[ \t]*\(",
        r"^[ \t]*(?:private|internal)?[ \t]*fun[ \t]+latestReleaseUrl[ \t]*\(",
        r"^[ \t]*(?:private|internal)?[ \t]*fun[ \t]+recentReleasesUrl[ \t]*\(",
    ):
        updated, offset = _remove_kotlin_decl(updated, decl)
        if offset is not None and insert_at is None:
            insert_at = offset

    if "BuildConfig.UPDATE_LATEST_RELEASE_URL" not in strip_kotlin_comments(updated):
        if insert_at is None:
            tv_prefix = _find_non_comment_match(
                updated, r"^[ \t]*(?:private|internal)?[ \t]*const[ \t]+val[ \t]+TV_APK_PREFIX\b", flags=re.M
            )
            if tv_prefix:
                insert_at = _find_line_start(updated, tv_prefix.start())
            else:
                obj_match = _find_non_comment_match(updated, r"\bobject\s+AppUpdateChecker\s*\{")
                if not obj_match:
                    raise SyncError("Upstream update-checker layout changed; manual integration is required.")
                insert_at = obj_match.end()
                updated = updated[:insert_at] + "\n" + updated[insert_at:]
                insert_at += 1

        block = _FORK_FEED_PROPERTIES
        if "fun recentReleasesUrlFor(" not in strip_kotlin_comments(updated):
            block += "\n" + _RECENT_HELPER
        updated = updated[:insert_at] + block + updated[insert_at:]
    elif "fun recentReleasesUrlFor(" not in strip_kotlin_comments(updated):
        anchor = _find_non_comment_match(updated, r"^[ \t]*private[ \t]+val[ \t]+recentReleasesUrl\b", flags=re.M)
        if anchor:
            line_end = updated.find("\n", anchor.start())
            pos = len(updated) if line_end == -1 else line_end + 1
            updated = updated[:pos] + "\n" + _RECENT_HELPER + updated[pos:]

    updated = _rewrite_check_and_candidate(updated)
    updated = _ensure_blank_feed_guard(updated)
    validate_update_checker(updated)
    return updated


def validate_update_checker(source: str) -> None:
    """Verify AppUpdateChecker.kt routes updates exclusively through BuildConfig.UPDATE_LATEST_RELEASE_URL."""
    code = strip_kotlin_comments(source)

    if "BuildConfig.UPDATE_LATEST_RELEASE_URL" not in code:
        raise SyncError("AppUpdateChecker.kt no longer reads BuildConfig.UPDATE_LATEST_RELEASE_URL.")

    for forbidden in (
        "kushagrasinghx/BitChord",
        "TeamBitChord/BitChord",
    ):
        if forbidden in code:
            raise SyncError(f"AppUpdateChecker.kt still references upstream feed repo: {forbidden}")

    for forbidden_symbol in (
        "RELEASE_REPOS",
        "RELEASE_REPO",
        "LATEST_RELEASE_URL",
        "RECENT_RELEASES_URL",
    ):
        if re.search(rf"\b{re.escape(forbidden_symbol)}\b", code):
            raise SyncError(f"AppUpdateChecker.kt still references upstream feed symbol: {forbidden_symbol}")

    if not re.search(r"\blatestReleaseUrl\b", code) or not re.search(r"\brecentReleasesUrl\b", code):
        raise SyncError("AppUpdateChecker.kt is missing latestReleaseUrl / recentReleasesUrl routing.")

    if "?per_page=30" not in code:
        raise SyncError("AppUpdateChecker.kt is missing TV ?per_page=30 recent releases query.")

    if not re.search(r"if\s*\(\s*latestReleaseUrl\.isBlank\(\)\s*\)\s*return@withContext", code):
        raise SyncError("AppUpdateChecker.kt is missing blank-feed guard in check().")

    for required in (
        "TV_APK_PREFIX",
        "findTvUpdate",
        "selectUpdateApk",
        "verifyDownload",
        "isNewer",
        "isExpectedPackage",
    ):
        if not re.search(rf"\b{re.escape(required)}\b", code):
            raise SyncError(f"AppUpdateChecker.kt is missing required symbol: {required}")


def validate_fork_gradle_feeds(app_gradle: str, tv_gradle: str) -> None:
    """Verify app/build.gradle.kts and tv/build.gradle.kts preserve fork package IDs and update feeds."""
    app_code = strip_kotlin_comments(app_gradle)
    tv_code = strip_kotlin_comments(tv_gradle)

    if f'"{FORK_APP_ID}"' not in app_code:
        raise SyncError("app/build.gradle.kts lost the Ride Companion applicationId.")
    if FORK_RELEASES_LATEST_URL not in app_code:
        raise SyncError("app/build.gradle.kts lost the fork UPDATE_LATEST_RELEASE_URL feed.")
    if FORK_APP_APK_PREFIX not in app_code:
        raise SyncError("app/build.gradle.kts lost the Ride-Companion-BitChord- UPDATE_APK_PREFIX.")

    if FORK_RELEASES_LATEST_URL not in tv_code:
        raise SyncError("tv/build.gradle.kts lost the fork UPDATE_LATEST_RELEASE_URL feed.")
    if TV_APK_PREFIX not in tv_code:
        raise SyncError("tv/build.gradle.kts lost the BitChordTV- UPDATE_APK_PREFIX.")

def validate_listen_together_defaults(app_gradle: str, tv_gradle: str) -> None:
    """Fail closed if the fork's compiled party backend default/override changes."""
    for path, source in (("app/build.gradle.kts", app_gradle), ("tv/build.gradle.kts", tv_gradle)):
        match = re.search(r'val\s+listenTogetherServer\s*:\s*String\s*=\s*\(', source)
        if not match:
            raise SyncError(f"{path} lost Listen Together server configuration.")
        opening = source.index("(", match.start())
        closing = find_matching_delimiter(source, opening, "(", ")")
        if closing == -1:
            raise SyncError(f"{path} has an unrecognized Listen Together server expression.")
        expression = strip_kotlin_comments(source[opening + 1:closing])
        expected = (
            'localProps.getProperty("LISTEN_TOGETHER_SERVER")?.trim()?.takeIf { it.isNotEmpty() }'
            ' ?: System.getenv("LISTEN_TOGETHER_SERVER")?.trim()?.takeIf { it.isNotEmpty() }'
            f' ?: "{FORK_LISTEN_TOGETHER_SERVER}"'
        )
        if re.sub(r"\s+", "", expression) != re.sub(r"\s+", "", expected):
            raise SyncError(f"{path} no longer preserves the fork's Listen Together server default and overrides.")
        if not re.search(r'buildConfigField\s*\(\s*"String"\s*,\s*"LISTEN_TOGETHER_SERVER"\s*,', source):
            raise SyncError(f"{path} lost the compiled Listen Together server field.")


def requested_fork_release(fork_parts: tuple[int, ...], existing_tags: set[str]) -> str | None:
    """An explicit checked-in request may ship a fork-only patch once, even when upstream is unchanged."""
    marker = Path(FORK_RELEASE_REQUEST)
    if not marker.exists():
        return None
    name = marker.read_text(encoding="utf-8").strip()
    if not re.fullmatch(r"[0-9]+(?:\.[0-9]+)+", name):
        raise SyncError("Invalid explicit fork release version.")
    parts = tuple(int(part) for part in name.split("."))
    if not compare_versions(parts, fork_parts):
        return None
    if f"v{name}" in existing_tags:
        raise SyncError(f"Requested fork release tag v{name} already exists.")
    return name


def prepare_fork_only_release(github_output_path: str | None) -> bool:
    version_file = Path("build.gradle.kts")
    base = version_file.read_text(encoding="utf-8")
    code, parts = read_version(base)
    requested = requested_fork_release(parts, set(git("tag", "-l").stdout.splitlines()))
    if requested is None:
        return False
    validate_fork_gradle_feeds(
        Path("app/build.gradle.kts").read_text(encoding="utf-8"),
        Path("tv/build.gradle.kts").read_text(encoding="utf-8"),
    )
    validate_listen_together_defaults(
        Path("app/build.gradle.kts").read_text(encoding="utf-8"),
        Path("tv/build.gradle.kts").read_text(encoding="utf-8"),
    )
    validate_update_checker(Path(UPDATE_CHECKER_PATH).read_text(encoding="utf-8"))
    version_file.write_text(update_build_gradle_versions(base, code + 1, requested), encoding="utf-8")
    git("add", "--", "build.gradle.kts")
    git("commit", "-m", f"Prepare explicit fork release {requested}")
    if github_output_path:
        with open(github_output_path, "a", encoding="utf-8") as output:
            output.write(f"sync_needed=true\nversion={requested}\ntag=v{requested}\n")
    print(f"Prepared explicit fork release {requested} (version code {code + 1}).")
    return True


# ---------------------------------------------------------------------------
# Translation XML conflict resolution
# ---------------------------------------------------------------------------


def is_translation_file(path: str) -> bool:
    return path.startswith("app/src/main/res/values") and path.endswith("/strings.xml")


def _resource_signature(element: ET.Element) -> tuple:
    return (
        element.tag,
        tuple(sorted(element.attrib.items())),
        element.text,
        tuple(_resource_signature(child) for child in list(element)),
    )


def _resource_map(source: str) -> dict[tuple[str, str], ET.Element]:
    root = ET.fromstring(source)
    return {
        (element.tag, element.attrib["name"]): element
        for element in list(root)
        if "name" in element.attrib
    }


def _serialize_element_clean(element: ET.Element) -> str:
    # Copy attributes/children without carrying over the source file's .tail whitespace.
    clone = ET.Element(element.tag, dict(element.attrib))
    clone.text = element.text
    for child in list(element):
        clone.append(child)
    return ET.tostring(clone, encoding="unicode").rstrip()


def resolve_translation_conflict_text(base: str, fork: str, upstream: str, path: str) -> str:
    base_items = _resource_map(base) if base.strip() else {}
    fork_items = _resource_map(fork)
    upstream_items = _resource_map(upstream)
    additions: list[ET.Element] = []
    changed: list[tuple[tuple[str, str], ET.Element]] = []

    for key, fork_item in fork_items.items():
        fork_value = _resource_signature(fork_item)
        if key not in base_items:
            if key not in upstream_items:
                additions.append(fork_item)
            elif _resource_signature(upstream_items[key]) != fork_value:
                if key == ("string", "app_name"):
                    changed.append((key, fork_item))
                else:
                    raise SyncError(f"Both branches added different translations for {path}: {key}")
            continue

        if _resource_signature(base_items[key]) == fork_value:
            continue
        if key not in upstream_items:
            raise SyncError(f"Upstream removed a fork translation in {path}: {key}")
        upstream_value = _resource_signature(upstream_items[key])
        if (
            upstream_value != _resource_signature(base_items[key])
            and upstream_value != fork_value
            and key != ("string", "app_name")
        ):
            raise SyncError(f"Both branches changed a translation in {path}: {key}")
        if upstream_value != fork_value:
            changed.append((key, fork_item))

    deleted = set(base_items) - set(fork_items)
    if deleted:
        raise SyncError(f"Fork translation deletions need review in {path}: {sorted(deleted)}")

    for (tag, name), item in changed:
        if tag != "string":
            raise SyncError(f"Unsupported changed fork translation in {path}: {(tag, name)}")
        pattern = rf'<{tag}\b(?=[^>]*\bname=["\']{re.escape(name)}["\'])[^>]*>.*?</{tag}>'
        rendered = _serialize_element_clean(item)
        upstream, count = re.subn(
            pattern,
            lambda _m, text=rendered: text,
            upstream,
            count=1,
            flags=re.S,
        )
        if count != 1:
            raise SyncError(f"Could not preserve fork translation {name} in {path}")

    if additions:
        closing = upstream.rfind("</resources>")
        if closing < 0:
            raise SyncError(f"Missing resources closing tag in {path}")
        rows = "\n".join("    " + _serialize_element_clean(item) for item in additions)
        upstream = upstream[:closing].rstrip() + "\n" + rows + "\n" + upstream[closing:]

    ET.fromstring(upstream)
    return upstream


def resolve_translation_conflict(path: str, merge_base: str, fork_base: str) -> None:
    base_res = git("show", f"{merge_base}:{path}", check=False)
    base = base_res.stdout if base_res.returncode == 0 else "<resources/>"
    fork = git("show", f"{fork_base}:{path}").stdout
    upstream = git("show", f"upstream/main:{path}").stdout
    resolved = resolve_translation_conflict_text(base, fork, upstream, path)
    Path(path).write_text(resolved, encoding="utf-8")
    git("add", "--", path)


# ---------------------------------------------------------------------------
# Git merge orchestration
# ---------------------------------------------------------------------------


def apply_fork_delta(path: str, merge_base: str, fork_base: str) -> None:
    git("checkout", "--theirs", "--", path)
    git("add", "--", path)
    patch = git("diff", "--binary", merge_base, fork_base, "--", path).stdout
    if not patch:
        return
    applied = subprocess.run(
        ["git", "apply", "--3way", "--index"],
        input=patch,
        text=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    if applied.returncode != 0:
        conflicts = git("diff", "--name-only", "--diff-filter=U", check=False).stdout.splitlines()
        git("merge", "--abort", check=False)
        details = ", ".join(conflicts) if conflicts else (applied.stderr or applied.stdout).strip()
        raise SyncError(
            f"Ride Companion changes no longer apply cleanly to {path}; "
            f"manual review is required. No update was published. {details}"
        )


def resolve_update_checker(path: str, merge_base: str, fork_base: str) -> None:
    git("checkout", "--theirs", "--", path)
    git("add", "--", path)
    patch = git("diff", "--binary", merge_base, fork_base, "--", path).stdout
    if patch:
        applied = subprocess.run(
            ["git", "apply", "--3way", "--index"],
            input=patch,
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
        )
        if applied.returncode == 0:
            candidate = Path(path).read_text(encoding="utf-8")
            try:
                validate_update_checker(candidate)
                return
            except SyncError:
                pass
        # Reset conflicted file back to clean upstream copy before structural transform.
        git("checkout", "--theirs", "--", path)

    upstream_source = Path(path).read_text(encoding="utf-8")
    resolved = transform_update_checker(upstream_source)
    Path(path).write_text(resolved, encoding="utf-8")
    git("add", "--", path)


def reviewed_conflict_matches(path: str) -> bool:
    expected = REVIEWED_CONFLICTS.get(path)
    if expected is None:
        return False
    actual = tuple(git("rev-parse", f":{stage}:{path}", check=False).stdout.strip()
                   for stage in (1, 2, 3))
    return actual == expected


def resolve_reviewed_conflict(path: str) -> None:
    if not reviewed_conflict_matches(path):
        raise SyncError(f"Unreviewed changes in {path}; manual conflict review is required.")

    if path == UPDATE_CHECKER_PATH:
        # Upstream 1.12 only changes its release repository selection and removes
        # the multi-repo helper. The fork deliberately owns release discovery;
        # retaining its existing checker preserves the signed feed and test helpers.
        resolved = git("show", f":2:{path}").stdout
        validate_update_checker(resolved)
    else:
        # Merge non-conflicting upstream edits as well as the fork changes.
        # Only the exact, reviewed conflict sides are selected.
        with tempfile.TemporaryDirectory() as directory:
            files = []
            for stage in (2, 1, 3):
                file = Path(directory) / str(stage)
                file.write_text(git("show", f":{stage}:{path}").stdout, encoding="utf-8")
                files.append(str(file))
            merge = git("merge-file", "-p", "--ours" if path == "README.md" else "--theirs",
                        *files, check=False)
        if merge.returncode != 0:
            raise SyncError(f"Could not resolve reviewed conflict: {path}")
        resolved = merge.stdout
        if path == "README.md":
            # Keep fork badges/downloads while adopting the upstream repo's new home.
            resolved = resolved.replace("github.com/kushagrasinghx/BitChord",
                                        "github.com/TeamBitChord/BitChord")
            resolved = resolved.replace("[kushagrasinghx/BitChord]", "[TeamBitChord/BitChord]")
        elif path == SOURCES_PATH:
            # Preserve upstream's in-dialog exception reporting, AND the fork's
            # IO dispatch for source rebuild/proxy reconfiguration. Keep the
            # busy flag correct on both test-only and save paths.
            old = """                val stored = runCatching {
                    if (isNew) SourceRegistry.add(found) else SourceRegistry.update(found)
                }
                if (stored.isSuccess) {
                    onSaved()
                } else {
                    statusIsGood = false
                    status = stored.exceptionOrNull()?.message ?: unreadable
                    busy = false
                }
            }"""
            new = """                val stored = withContext(Dispatchers.IO) {
                    runCatching {
                        if (isNew) SourceRegistry.add(found) else SourceRegistry.update(found)
                    }
                }
                busy = false
                if (stored.isSuccess) {
                    onSaved()
                } else {
                    statusIsGood = false
                    status = stored.exceptionOrNull()?.message ?: unreadable
                }
            } else {
                busy = false
            }"""
            if resolved.count(old) != 1:
                raise SyncError(f"Reviewed source editor hunk changed in {path}")
            resolved = resolved.replace(old, new)

    Path(path).write_text(resolved, encoding="utf-8")
    git("add", "--", path)


def can_resolve_path(path: str) -> bool:
    return (
        reviewed_conflict_matches(path)
        or path == "build.gradle.kts"
        or path.startswith(".github/workflows/")
        or path in FORK_OWNED_SCRIPTS
        or path.startswith("web/")
        or is_translation_file(path)
        or path == UPDATE_CHECKER_PATH
        or path in APPLY_DELTA_PATHS
    )


def run_sync(github_output_path: str | None = None) -> int:
    fork_base = git("rev-parse", "HEAD").stdout.strip()
    fork_workflows = set(
        git("ls-tree", "-r", "--name-only", fork_base, "--", ".github/workflows").stdout.splitlines(),
    )
    upstream_workflows = set(
        git("ls-tree", "-r", "--name-only", "upstream/main", "--", ".github/workflows").stdout.splitlines(),
    )
    merge_base = git("merge-base", fork_base, "upstream/main").stdout.strip()

    if git("merge-base", "--is-ancestor", "upstream/main", "HEAD", check=False).returncode == 0:
        if prepare_fork_only_release(github_output_path):
            return 0
        if github_output_path:
            with open(github_output_path, "a", encoding="utf-8") as output:
                output.write("sync_needed=false\n")
        print("Fork already includes upstream main; no release is needed.")
        return 0

    fork_code, fork_parts = read_version(git("show", "HEAD:build.gradle.kts").stdout)
    upstream_code, upstream_parts = read_version(git("show", "upstream/main:build.gradle.kts").stdout)
    existing_tags = set(git("tag", "-l").stdout.splitlines())

    merge = git("merge", "--no-ff", "--no-edit", "upstream/main", check=False)
    if merge.returncode != 0:
        conflicts = git("diff", "--name-only", "--diff-filter=U").stdout.splitlines()
        can_resolve = bool(conflicts) and all(can_resolve_path(path) for path in conflicts)
        if not can_resolve:
            git("merge", "--abort", check=False)
            details = ", ".join(conflicts) if conflicts else "unknown merge failure"
            raise SyncError(
                "Upstream update needs manual conflict review; no update was published. "
                f"Conflicting files: {details}"
            )

        for path in conflicts:
            if reviewed_conflict_matches(path):
                resolve_reviewed_conflict(path)
            elif path == "build.gradle.kts":
                git("checkout", "--theirs", "--", path)
                git("add", "--", path)
            elif path.startswith(".github/workflows/"):
                if path in fork_workflows:
                    git("checkout", fork_base, "--", path)
                    git("add", "--", path)
                else:
                    git("rm", "-f", "--ignore-unmatch", "--", path, check=False)
            elif path in FORK_OWNED_SCRIPTS:
                git("checkout", fork_base, "--", path)
                git("add", "--", path)
            elif path.startswith("web/"):
                git("rm", "-f", "--ignore-unmatch", "--", path, check=False)
            elif is_translation_file(path):
                git("checkout", "--theirs", "--", path)
                resolve_translation_conflict(path, merge_base, fork_base)
            elif path == UPDATE_CHECKER_PATH:
                resolve_update_checker(path, merge_base, fork_base)
            else:
                apply_fork_delta(path, merge_base, fork_base)

        commit = git("commit", "--no-edit", check=False)
        if commit.returncode != 0:
            raise SyncError(commit.stderr or "Could not complete the auto-resolved merge")

    # Keep CI, release automation, and fork sync scripts owned by this fork.
    for path in sorted(fork_workflows):
        git("checkout", fork_base, "--", path)
    for path in sorted(upstream_workflows - fork_workflows):
        git("rm", "-f", "--ignore-unmatch", "--", path, check=False)
    for path in sorted(FORK_OWNED_SCRIPTS):
        if Path(path).exists() or git("cat-file", "-e", f"{fork_base}:{path}", check=False).returncode == 0:
            git("checkout", fork_base, "--", path)
    github_paths = [p for p in (".github/workflows", ".github/scripts") if Path(p).exists()]
    if github_paths:
        git("add", "-A", "--", *github_paths)

    # Unconditionally validate update feed even when git merged without conflicts.
    checker_path = Path(UPDATE_CHECKER_PATH)
    checker_source = checker_path.read_text(encoding="utf-8")
    try:
        validate_update_checker(checker_source)
    except SyncError:
        transformed = transform_update_checker(checker_source)
        checker_path.write_text(transformed, encoding="utf-8")
        git("add", "--", UPDATE_CHECKER_PATH)

    validate_fork_gradle_feeds(
        Path("app/build.gradle.kts").read_text(encoding="utf-8"),
        Path("tv/build.gradle.kts").read_text(encoding="utf-8"),
    )

    version_file = Path("build.gradle.kts")
    release_code, release_name = compute_next_version(
        fork_code, fork_parts, upstream_code, upstream_parts, existing_tags=existing_tags,
    )
    updated_gradle = update_build_gradle_versions(
        version_file.read_text(encoding="utf-8"), release_code, release_name,
    )
    version_file.write_text(updated_gradle, encoding="utf-8")

    git("add", "--", "build.gradle.kts")
    git("commit", "-m", f"Prepare BitChord upstream sync release {release_name}")

    if github_output_path:
        with open(github_output_path, "a", encoding="utf-8") as output:
            output.write("sync_needed=true\n")
            output.write(f"version={release_name}\n")
            output.write(f"tag=v{release_name}\n")
    print(f"Prepared BitChord for Ride Companion {release_name} (version code {release_code}).")
    return 0


def main() -> int:
    return run_sync(os.environ.get("GITHUB_OUTPUT"))


if __name__ == "__main__":
    raise SystemExit(main())

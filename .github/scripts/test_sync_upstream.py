#!/usr/bin/env python3
"""Regression tests for .github/scripts/sync_upstream.py."""

from __future__ import annotations

import os
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sync_upstream  # noqa: E402


OLD_UPSTREAM_CHECKER = """package com.music.bitchord.data

import android.content.Context
import com.music.bitchord.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object AppUpdateChecker {
    private const val RELEASES_URL =
        "https://api.github.com/repos/kushagrasinghx/BitChord/releases"
    private const val LATEST_RELEASE_URL = "$RELEASES_URL/latest"
    /** Newest first; how far back the TV app looks for the last release that shipped it. */
    private const val RECENT_RELEASES_URL = "$RELEASES_URL?per_page=30"
    private const val TV_APK_PREFIX = "BitChordTV-"

    internal data class Candidate(val release: Any, val version: String, val asset: Any?)

    suspend fun check() = withContext(Dispatchers.IO) {
        runCatching {
            val prefix = BuildConfig.UPDATE_APK_PREFIX
            val abis = emptyList<String>()
            val isTv = prefix == TV_APK_PREFIX
            val request = Request.Builder()
                .url(if (isTv) RECENT_RELEASES_URL else LATEST_RELEASE_URL)
                .build()
        }
    }

    internal fun findTvUpdate() = Unit
    internal fun selectUpdateApk() = Unit
    internal fun verifyDownload() = Unit
    internal fun isExpectedPackage() = true
    private fun isNewer() = false
}
"""


NEW_UPSTREAM_CHECKER = """package com.music.bitchord.data

import com.music.bitchord.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object AppUpdateChecker {
    /**
     * Where releases are published. The repo is moving to the TeamBitChord
     * organization, from v1.12 on; until the move, the new repo doesn't exist.
     */
    private val RELEASE_REPOS = listOf("TeamBitChord/BitChord", "kushagrasinghx/BitChord")

    private fun releasesUrl(repo: String) = "https://api.github.com/repos/$repo/releases"
    private fun latestReleaseUrl(repo: String) = "${releasesUrl(repo)}/latest"
    /** Newest first; how far back the TV app looks for the last release that shipped it. */
    private fun recentReleasesUrl(repo: String) = "${releasesUrl(repo)}?per_page=30"
    private const val TV_APK_PREFIX = "BitChordTV-"

    internal data class Candidate(val release: Any, val version: String, val asset: Any?)

    suspend fun check() = withContext(Dispatchers.IO) {
        runCatching {
            val prefix = BuildConfig.UPDATE_APK_PREFIX
            val abis = Build.SUPPORTED_ABIS.toList()
            val isTv = prefix == TV_APK_PREFIX
            val candidate = newest(RELEASE_REPOS.map { repo -> candidateFrom(repo, isTv, abis, prefix) })
                ?: return@runCatching
        }
    }

    private fun candidateFrom(repo: String, isTv: Boolean, abis: List<String>, prefix: String): Candidate? =
        runCatching {
            val request = Request.Builder()
                .url(if (isTv) recentReleasesUrl(repo) else latestReleaseUrl(repo))
                .build()
            null
        }.getOrNull()

    internal fun newest(candidates: List<Candidate?>): Candidate? = candidates.filterNotNull().firstOrNull()
    internal fun findTvUpdate() = Unit
    internal fun selectUpdateApk() = Unit
    internal fun verifyDownload() = Unit
    internal fun isExpectedPackage() = true
    private fun isNewer() = false
}
"""


REFORMATTED_UPSTREAM_CHECKER = """package com.music.bitchord.data

import com.music.bitchord.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object AppUpdateChecker {
    // Comment with braces { } and old URL: https://api.github.com/repos/kushagrasinghx/BitChord/releases
    private val RELEASE_REPOS =
        listOf(
            "TeamBitChord/BitChord",
            "kushagrasinghx/BitChord",
        )

    private fun releasesUrl(repo: String): String {
        return "https://api.github.com/repos/$repo/releases"
    }

    private fun latestReleaseUrl(repo: String) =
        "${releasesUrl(repo)}/latest"

    /* Multi-line /* nested */ comment */
    private fun recentReleasesUrl(repo: String): String = "${releasesUrl(repo)}?per_page=30"

    private const val TV_APK_PREFIX = "BitChordTV-"

    internal data class Candidate(val release: Any, val version: String, val asset: Any?)

    suspend fun check(
    ) = withContext( Dispatchers.IO ) {
        // Extra comment before runCatching
        runCatching {
            val prefix = BuildConfig.UPDATE_APK_PREFIX
            val abis = Build.SUPPORTED_ABIS.toList()
            val isTv = prefix == TV_APK_PREFIX
            val candidate = newest(
                RELEASE_REPOS.map { repo ->
                    candidateFrom(repo, isTv, abis, prefix)
                }
            ) ?: return@runCatching
        }
    }

    private fun candidateFrom(
        repo: String,
        isTv: Boolean,
        abis: List<String>,
        prefix: String,
    ): Candidate? {
        return runCatching {
            val request = Request.Builder()
                .url(
                    if (isTv) recentReleasesUrl(repo) else latestReleaseUrl(repo)
                )
                .build()
            null
        }.getOrNull()
    }

    internal fun newest(candidates: List<Candidate?>): Candidate? = candidates.filterNotNull().firstOrNull()
    internal fun findTvUpdate() = Unit
    internal fun selectUpdateApk() = Unit
    internal fun verifyDownload() = Unit
    internal fun isExpectedPackage() = true
    private fun isNewer() = false
}
"""


class SyncUpstreamTest(unittest.TestCase):
    def test_transforms_new_upstream_multi_repo_layout(self) -> None:
        result = sync_upstream.transform_update_checker(NEW_UPSTREAM_CHECKER)
        sync_upstream.validate_update_checker(result)
        self.assertIn("BuildConfig.UPDATE_LATEST_RELEASE_URL", result)
        self.assertIn("if (latestReleaseUrl.isBlank()) return@withContext", result)
        self.assertIn("if (feedUrl.isBlank()) return null", result)
        self.assertIn("candidateFromFeedUrl(if (isTv) recentReleasesUrl else latestReleaseUrl", result)

    def test_transforms_reformatted_kotlin_with_comments_and_block_bodies(self) -> None:
        result = sync_upstream.transform_update_checker(REFORMATTED_UPSTREAM_CHECKER)
        sync_upstream.validate_update_checker(result)
        self.assertIn("BuildConfig.UPDATE_LATEST_RELEASE_URL", result)
        self.assertIn("if (latestReleaseUrl.isBlank()) return@withContext", result)
        self.assertIn("if (feedUrl.isBlank()) return null", result)

    def test_transforms_old_single_url_upstream_layout(self) -> None:
        result = sync_upstream.transform_update_checker(OLD_UPSTREAM_CHECKER)
        sync_upstream.validate_update_checker(result)
        self.assertIn("if (isTv) recentReleasesUrl else latestReleaseUrl", result)

    def test_rejects_unrecognized_checker_missing_check_or_core_helpers(self) -> None:
        broken = NEW_UPSTREAM_CHECKER.replace("suspend fun check()", "suspend fun poll()")
        with self.assertRaises(sync_upstream.SyncError):
            sync_upstream.transform_update_checker(broken)

    def test_validates_fork_gradle_feeds(self) -> None:
        app_ok = (
            'applicationId = "com.ridecompanion.bitchord"\n'
            'val u = "https://api.github.com/repos/saappleg/BitChord-Ride-Companion/releases/latest"\n'
            'buildConfigField("String", "UPDATE_APK_PREFIX", "\\"Ride-Companion-BitChord-\\"")\n'
        )
        tv_ok = (
            'val u = "https://api.github.com/repos/saappleg/BitChord-Ride-Companion/releases/latest"\n'
            'buildConfigField("String", "UPDATE_APK_PREFIX", "\\"BitChordTV-\\"")\n'
        )
        sync_upstream.validate_fork_gradle_feeds(app_ok, tv_ok)

        with self.assertRaises(sync_upstream.SyncError):
            sync_upstream.validate_fork_gradle_feeds(
                app_ok.replace("saappleg/BitChord-Ride-Companion", "kushagrasinghx/BitChord"),
                tv_ok,
            )

    def test_translation_conflict_preserves_indentation_and_handles_missing_base(self) -> None:
        fork = "<resources>\n    <string name='app_name'>BitChord Ride</string>\n    <string name=\"fork_only\">Hi</string>\n</resources>\n"
        upstream = "<resources>\n    <string name=\"app_name\">BitChord</string>\n    <string name=\"new_up\">Up</string>\n</resources>\n"
        merged = sync_upstream.resolve_translation_conflict_text("", fork, upstream, "app/src/main/res/values/strings.xml")
        self.assertIn('name="app_name">BitChord Ride</string>', merged)
        self.assertIn('name="new_up">Up</string>', merged)
        self.assertIn('name="fork_only">Hi</string>', merged)
        self.assertNotIn("        <string", merged)

    def test_version_bump_avoids_existing_tags_and_stays_monotonic(self) -> None:
        code, name = sync_upstream.compute_next_version(48, (1, 11), 47, (1, 11, 1))
        self.assertEqual((49, "1.11.1"), (code, name))

        code2, name2 = sync_upstream.compute_next_version(
            49, (1, 11, 1), 47, (1, 11, 1), existing_tags={"v1.11.2"}
        )
        self.assertEqual((50, "1.11.3"), (code2, name2))

    def test_end_to_end_repo_sync_idempotency_and_reformatted_upstream_merge(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            upstream_dir = root / "upstream"
            fork_dir = root / "fork"

            def run(cmd: list[str], cwd: Path) -> str:
                res = subprocess.run(cmd, cwd=cwd, check=True, text=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
                return res.stdout.strip()

            upstream_dir.mkdir()
            run(["git", "init", "-b", "main"], upstream_dir)
            run(["git", "config", "user.name", "Test"], upstream_dir)
            run(["git", "config", "user.email", "test@example.com"], upstream_dir)

            (upstream_dir / "build.gradle.kts").write_text(
                'extra["bitchordVersionCode"] = 45\nextra["bitchordVersionName"] = "1.11"\nextra["bitchordBetaSuffix"] = ""\n',
                encoding="utf-8",
            )
            (upstream_dir / "app").mkdir()
            (upstream_dir / "tv").mkdir()
            (upstream_dir / "app/build.gradle.kts").write_text(
                'applicationId = "com.music.bitchord"\nUPDATE_APK_PREFIX = "BitChord-"\n',
                encoding="utf-8",
            )
            (upstream_dir / "tv/build.gradle.kts").write_text(
                'UPDATE_APK_PREFIX = "BitChordTV-"\n',
                encoding="utf-8",
            )
            checker = upstream_dir / sync_upstream.UPDATE_CHECKER_PATH
            checker.parent.mkdir(parents=True, exist_ok=True)
            checker.write_text(OLD_UPSTREAM_CHECKER, encoding="utf-8")
            run(["git", "add", "."], upstream_dir)
            run(["git", "commit", "-m", "upstream base"], upstream_dir)

            run(["git", "clone", str(upstream_dir), str(fork_dir)], root)
            run(["git", "config", "user.name", "Test"], fork_dir)
            run(["git", "config", "user.email", "test@example.com"], fork_dir)
            run(["git", "remote", "add", "upstream", str(upstream_dir)], fork_dir)

            (fork_dir / "build.gradle.kts").write_text(
                'extra["bitchordVersionCode"] = 48\nextra["bitchordVersionName"] = "1.11"\nextra["bitchordBetaSuffix"] = ""\n',
                encoding="utf-8",
            )
            (fork_dir / "app/build.gradle.kts").write_text(
                f'applicationId = "{sync_upstream.FORK_APP_ID}"\n'
                f'val updateLatestReleaseUrl = "{sync_upstream.FORK_RELEASES_LATEST_URL}"\n'
                f'UPDATE_APK_PREFIX = "{sync_upstream.FORK_APP_APK_PREFIX}"\n',
                encoding="utf-8",
            )
            (fork_dir / "tv/build.gradle.kts").write_text(
                f'val updateLatestReleaseUrl = "{sync_upstream.FORK_RELEASES_LATEST_URL}"\n'
                f'UPDATE_APK_PREFIX = "{sync_upstream.TV_APK_PREFIX}"\n',
                encoding="utf-8",
            )
            fork_checker = fork_dir / sync_upstream.UPDATE_CHECKER_PATH
            fork_checker.write_text(sync_upstream.transform_update_checker(OLD_UPSTREAM_CHECKER), encoding="utf-8")
            run(["git", "add", "."], fork_dir)
            run(["git", "commit", "-m", "fork customizations"], fork_dir)

            # Advance upstream with reformatted multi-repo AppUpdateChecker and version 1.11.1 (47)
            (upstream_dir / "build.gradle.kts").write_text(
                'extra["bitchordVersionCode"] = 47\nextra["bitchordVersionName"] = "1.11.1"\nextra["bitchordBetaSuffix"] = ""\n',
                encoding="utf-8",
            )
            checker.write_text(REFORMATTED_UPSTREAM_CHECKER, encoding="utf-8")
            run(["git", "add", "."], upstream_dir)
            run(["git", "commit", "-m", "upstream 1.11.1"], upstream_dir)

            run(["git", "fetch", "--no-tags", "upstream", "main:refs/remotes/upstream/main"], fork_dir)

            prev_cwd = Path.cwd()
            out_file = root / "gh_output.txt"
            try:
                os.chdir(fork_dir)
                rc = sync_upstream.run_sync(str(out_file))
                self.assertEqual(0, rc)
                out_text = out_file.read_text(encoding="utf-8")
                self.assertIn("sync_needed=true\n", out_text)
                self.assertIn("version=1.11.1\n", out_text)
                self.assertIn("tag=v1.11.1\n", out_text)
                sync_upstream.validate_update_checker(fork_checker.read_text(encoding="utf-8"))
                code, parts = sync_upstream.read_version((fork_dir / "build.gradle.kts").read_text(encoding="utf-8"))
                self.assertEqual((49, (1, 11, 1)), (code, parts))

                # Second run must be idempotent (sync_needed=false)
                out_file2 = root / "gh_output2.txt"
                rc2 = sync_upstream.run_sync(str(out_file2))
                self.assertEqual(0, rc2)
                self.assertEqual("sync_needed=false\n", out_file2.read_text(encoding="utf-8"))
            finally:
                os.chdir(prev_cwd)

    def test_reviewed_conflicts_are_guarded_by_all_three_blob_ids(self) -> None:
        path = sync_upstream.SOURCES_PATH
        expected = sync_upstream.REVIEWED_CONFLICTS[path]

        def fake_git(*args, **kwargs):
            stage = int(args[1][1])
            return subprocess.CompletedProcess(args, 0, expected[stage - 1] + "\n", "")

        with patch.object(sync_upstream, "git", side_effect=fake_git):
            self.assertTrue(sync_upstream.reviewed_conflict_matches(path))
            self.assertTrue(sync_upstream.can_resolve_path(path))
        for stage in range(3):
            changed = list(expected)
            changed[stage] = "0" * 40
            with patch.object(sync_upstream, "git", side_effect=[
                subprocess.CompletedProcess([], 0, value + "\n", "") for value in changed
            ]):
                self.assertFalse(sync_upstream.can_resolve_path(path))
        with patch.object(sync_upstream, "reviewed_conflict_matches", return_value=False):
            with self.assertRaises(sync_upstream.SyncError):
                sync_upstream.resolve_reviewed_conflict(path)

    def test_singular_upstream_release_repo_is_not_a_valid_fork_feed(self) -> None:
        repo = Path(__file__).resolve().parents[2]
        checker = (repo / sync_upstream.UPDATE_CHECKER_PATH).read_text(encoding="utf-8")
        checker = checker.replace('private val latestReleaseUrl =', 'private val RELEASE_REPO = "other/repo"\n    private val latestReleaseUrl =')
        with self.assertRaises(sync_upstream.SyncError):
            sync_upstream.validate_update_checker(checker)

    def test_listen_together_default_and_blank_override_guard(self) -> None:
        root = Path(__file__).resolve().parents[2]
        app = (root / "app/build.gradle.kts").read_text()
        tv = (root / "tv/build.gradle.kts").read_text()
        sync_upstream.validate_listen_together_defaults(app, tv)
        for broken in (
            app.replace(sync_upstream.FORK_LISTEN_TOGETHER_SERVER, "https://wrong.example"),
            app.replace("?.trim()?.takeIf { it.isNotEmpty() }", "", 1),
            app.replace('"LISTEN_TOGETHER_SERVER",', '"NOT_THE_SERVER",', 1),
        ):
            with self.assertRaises(sync_upstream.SyncError):
                sync_upstream.validate_listen_together_defaults(broken, tv)
        with self.assertRaises(sync_upstream.SyncError):
            sync_upstream.validate_listen_together_defaults(app, tv.replace(sync_upstream.FORK_LISTEN_TOGETHER_SERVER, "https://wrong.example"))

    def test_explicit_fork_release_request_is_one_shot_and_does_not_replace_tags(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            marker = Path(temp) / "release-request.txt"
            with patch.object(sync_upstream, "FORK_RELEASE_REQUEST", str(marker)):
                self.assertIsNone(sync_upstream.requested_fork_release((1, 12), set()))
                marker.write_text("1.12.1\n")
                self.assertEqual("1.12.1", sync_upstream.requested_fork_release((1, 12), set()))
                self.assertIsNone(sync_upstream.requested_fork_release((1, 12, 1), {"v1.12.1"}))
                self.assertIsNone(sync_upstream.requested_fork_release((1, 13), {"v1.12.1"}))
                with self.assertRaises(sync_upstream.SyncError):
                    sync_upstream.requested_fork_release((1, 12), {"v1.12.1"})
                marker.write_text("invalid")
                with self.assertRaises(sync_upstream.SyncError):
                    sync_upstream.requested_fork_release((1, 12), set())

    def test_current_repo_update_checker_and_gradle_feeds_pass_validation(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        checker = (repo_root / sync_upstream.UPDATE_CHECKER_PATH).read_text(encoding="utf-8")
        app_gradle = (repo_root / "app/build.gradle.kts").read_text(encoding="utf-8")
        tv_gradle = (repo_root / "tv/build.gradle.kts").read_text(encoding="utf-8")
        sync_upstream.validate_update_checker(checker)
        sync_upstream.validate_fork_gradle_feeds(app_gradle, tv_gradle)

    def test_clean_non_conflicting_merge_still_validates_and_fixes_update_feed(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            upstream_dir = root / "upstream"
            fork_dir = root / "fork"

            def run(cmd: list[str], cwd: Path) -> str:
                res = subprocess.run(cmd, cwd=cwd, check=True, text=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
                return res.stdout.strip()

            upstream_dir.mkdir()
            run(["git", "init", "-b", "main"], upstream_dir)
            run(["git", "config", "user.name", "Test"], upstream_dir)
            run(["git", "config", "user.email", "test@example.com"], upstream_dir)
            (upstream_dir / "build.gradle.kts").write_text(
                'extra["bitchordVersionCode"] = 48\nextra["bitchordVersionName"] = "1.11.1"\nextra["bitchordBetaSuffix"] = ""\n',
                encoding="utf-8",
            )
            (upstream_dir / "app").mkdir()
            (upstream_dir / "tv").mkdir()
            (upstream_dir / "app/build.gradle.kts").write_text(
                f'applicationId = "{sync_upstream.FORK_APP_ID}"\n'
                f'val u = "{sync_upstream.FORK_RELEASES_LATEST_URL}"\n'
                f'UPDATE_APK_PREFIX = "{sync_upstream.FORK_APP_APK_PREFIX}"\n',
                encoding="utf-8",
            )
            (upstream_dir / "tv/build.gradle.kts").write_text(
                f'val u = "{sync_upstream.FORK_RELEASES_LATEST_URL}"\n'
                f'UPDATE_APK_PREFIX = "{sync_upstream.TV_APK_PREFIX}"\n',
                encoding="utf-8",
            )
            checker = upstream_dir / sync_upstream.UPDATE_CHECKER_PATH
            checker.parent.mkdir(parents=True, exist_ok=True)
            checker.write_text(sync_upstream.transform_update_checker(OLD_UPSTREAM_CHECKER), encoding="utf-8")
            run(["git", "add", "."], upstream_dir)
            run(["git", "commit", "-m", "base"], upstream_dir)

            run(["git", "clone", str(upstream_dir), str(fork_dir)], root)
            run(["git", "config", "user.name", "Test"], fork_dir)
            run(["git", "config", "user.email", "test@example.com"], fork_dir)
            run(["git", "remote", "add", "upstream", str(upstream_dir)], fork_dir)

            # Upstream makes a non-conflicting change that reverts AppUpdateChecker to upstream multi-repo feed
            checker.write_text(NEW_UPSTREAM_CHECKER, encoding="utf-8")
            (upstream_dir / "build.gradle.kts").write_text(
                'extra["bitchordVersionCode"] = 49\nextra["bitchordVersionName"] = "1.11.2"\nextra["bitchordBetaSuffix"] = ""\n',
                encoding="utf-8",
            )
            run(["git", "add", "."], upstream_dir)
            run(["git", "commit", "-m", "upstream reverts feed cleanly"], upstream_dir)
            run(["git", "fetch", "--no-tags", "upstream", "main:refs/remotes/upstream/main"], fork_dir)

            prev_cwd = Path.cwd()
            out_file = root / "gh_out.txt"
            try:
                os.chdir(fork_dir)
                rc = sync_upstream.run_sync(str(out_file))
                self.assertEqual(0, rc)
                sync_upstream.validate_update_checker((fork_dir / sync_upstream.UPDATE_CHECKER_PATH).read_text(encoding="utf-8"))
            finally:
                os.chdir(prev_cwd)


if __name__ == "__main__":
    unittest.main()

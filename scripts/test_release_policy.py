"""Negative controls for the scoped RC92 review."""

import unittest
from release_policy import MERGES, check_sdk_graph, review_history


class PolicyTest(unittest.TestCase):
    def test_new_merge_requires_verified_github_record(self):
        oid = "1" * 40
        row = "\0".join(
            (oid, "a b", "user@users.noreply.github.com", "noreply@github.com")
        )
        signature = {"verified": True, "reason": "valid", "signature": "fixture"}
        item = {
            "sha": oid,
            "committer": {"id": 19864447, "login": "web-flow"},
            "commit": {
                "verification": signature,
                "committer": {"email": "noreply@github.com"},
            },
            "parents": [{"sha": "a"}, {"sha": "b"}],
        }
        pr = {
            "base": {"ref": "main", "repo": {"id": 1514291560}},
            "head": {"sha": "b"},
            "merged_at": "2026-12-28T03:09:40Z",
            "merge_commit_sha": oid,
        }
        records = {f"commits/{oid}": item, f"commits/{oid}/pulls": [pr]}
        self.assertEqual(review_history([row]), (1, 0, 1))
        self.assertEqual(review_history([row], records.__getitem__), (1, 1, 0))
        private = row.replace("user@users.noreply.github.com", "user@example.invalid")
        self.assertEqual(review_history([private], records.__getitem__)[2], 1)
        for obj, key, bad in [
            (item, "sha", "2" * 40),
            (item["committer"], "id", 1),
            (item, "parents", list(reversed(item["parents"]))),
            (signature, "verified", False),
            (signature, "signature", None),
            (signature, "reason", "invalid"),
            (pr["base"]["repo"], "id", 1),
            (pr["base"], "ref", "other"),
            (pr["head"], "sha", "c"),
            (pr, "merge_commit_sha", "other"),
            (pr, "merged_at", None),
        ]:
            with self.subTest(key=key):
                original = obj[key]
                obj[key] = bad
                self.assertEqual(review_history([row], records.__getitem__), (1, 0, 1))
                obj[key] = original
        with self.assertRaises(KeyError):
            review_history([row], {}.__getitem__)

    def test_merge_identities(self):
        user = "12+example@users.noreply.github.com"
        service = "noreply@github.com"

        def row(oid, author=user, committer=service, parents="a b"):
            return "\0".join((oid, parents, author, committer))

        self.assertEqual(len(MERGES), 21)
        self.assertEqual(review_history(map(row, MERGES)), (21, 21, 0))
        oid = min(MERGES)
        self.assertEqual(
            review_history([row("a", committer=user, parents="")]), (1, 0, 0)
        )
        for bad in [
            row("0" * 40),
            row(oid, parents="a"),
            row(oid, parents="a b c"),
            row(oid, author=service),
            row(oid, committer="other@github.com"),
            row(oid, author="private@example.invalid"),
            row(oid, committer="x@x@users.noreply.github.com"),
        ]:
            self.assertGreater(review_history([bad])[2], 0)
        with self.assertRaises(ValueError):
            review_history([])

    def test_sdk_only(self):
        graph = [
            "org.springframework.boot:spring-boot:4.0.10",
            "org.springframework.boot:spring-boot-autoconfigure:4.0.10",
            *[
                f"org.springframework:spring-{module}:7.0.11"
                for module in ("core", "beans", "web", "webmvc")
            ],
        ]
        check_sdk_graph(graph)
        for extra in (
            "org.springframework.boot:spring-boot-starter-jdbc:3.5.16",
            "org.springframework:spring-context:6.2.19",
            "io.github.balus13.cacheoncue:cacheoncue-spring-boot-starter:3.0.0-RC92",
            "com.microsoft.onnxruntime:onnxruntime:1.20.0",
            "ai.catboost:catboost:1.2.10",
        ):
            with self.assertRaises(ValueError):
                check_sdk_graph(graph + [extra])
        for incomplete in (
            [],
            graph[1:],
            [x.replace("4.0.10", "4.0.9") for x in graph],
        ):
            with self.assertRaises(ValueError):
                check_sdk_graph(incomplete)


if __name__ == "__main__":
    unittest.main()

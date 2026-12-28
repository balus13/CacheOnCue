"""Offline controls for the GitHub environment review."""

import unittest
from registry_guards import validate


class GuardTest(unittest.TestCase):
    def setUp(self):
        self.owner = {"type": "User", "reviewer": {"login": "balus13", "id": 3013899}}
        self.rule = {
            "type": "required_reviewers",
            "prevent_self_review": False,
            "reviewers": [self.owner],
        }
        self.env = {
            "name": "npm",
            "can_admins_bypass": False,
            "deployment_branch_policy": {
                "protected_branches": False,
                "custom_branch_policies": True,
            },
            "protection_rules": [self.rule],
        }
        self.tag = {"type": "tag", "name": "v3.0.0"}
        self.rules = {"total_count": 1, "branch_policies": [self.tag]}

    def test_exact(self):
        for name in ("npm", "nuget", "pypi"):
            validate(name, dict(self.env, name=name), self.rules)

    def test_refs(self):
        for policy in (
            dict(self.tag, type="branch"),
            dict(self.tag, name="v*"),
            dict(self.tag, name="v3.0.0-RC92"),
        ):
            with self.assertRaises(ValueError):
                validate("npm", self.env, dict(self.rules, branch_policies=[policy]))
        with self.assertRaises(ValueError):
            validate("npm", self.env, dict(self.rules, total_count=2))

    def test_approval(self):
        for change in (
            {"can_admins_bypass": True},
            {"protection_rules": []},
            {"deployment_branch_policy": None},
            {"protection_rules": [dict(self.rule, reviewers=[self.owner, self.owner])]},
        ):
            with self.assertRaises(ValueError):
                validate("npm", dict(self.env, **change), self.rules)


if __name__ == "__main__":
    unittest.main()

import importlib.util
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("variant_parity", Path(__file__).with_name("variant-parity.py"))
variant_parity = importlib.util.module_from_spec(spec)
spec.loader.exec_module(variant_parity)

REPO = Path(__file__).resolve().parents[2]


def manifest(package, permissions=(), receivers=()):
    lines = [
        "N: android=http://schemas.android.com/apk/res/android (line=2)",
        "  E: manifest (line=2)",
        f'      A: package="{package}" (Raw: "{package}")',
        '      A: android:versionName(0x0101021c)="1.0" (Raw: "1.0")',
    ]
    for permission in permissions:
        lines += ["    E: uses-permission (line=5)", f'        A: android:name(0x01010003)="{permission}" (Raw: "{permission}")']
    lines += ["    E: application (line=7)", "        A: android:icon(0x01010002)=@0x7f0e0000"]
    for receiver in receivers:
        lines += [
            "      E: receiver (line=9)",
            f'          A: android:name(0x01010003)="{receiver}" (Raw: "{receiver}")',
            "          A: android:exported(0x01010010)=(type 0x12)0xffffffff",
            "        E: intent-filter (line=10)",
            "          E: action (line=11)",
            f'              A: android:name(0x01010003)="{package}.action.PING" (Raw: "{package}.action.PING")',
        ]
    return "\n".join(lines)


def variant(package, permissions=(), receivers=(), packages=(), libs=(), assets=()):
    entries = variant_parity.manifest_entries(manifest(package, permissions, receivers), package, "app.fresence")
    return {**entries, "package": set(packages), "lib": set(libs), "asset": set(assets)}


def compare(dev, release, allow=""):
    return variant_parity.compare(dev, release, variant_parity.parse_allow(allow))[0]


class ManifestTest(unittest.TestCase):
    def test_identical_manifests_differ_in_nothing(self):
        self.assertEqual(compare(variant("app.fresence", ["a.B"]), variant("app.fresence", ["a.B"])), [])

    def test_a_permission_only_dev_declares_is_a_difference(self):
        differences = compare(variant("app.fresence", ["a.B", "a.C"]), variant("app.fresence", ["a.B"]))
        self.assertEqual(differences, ["only in dev: permission uses-permission:a.C"])

    def test_a_permission_only_release_declares_is_a_difference(self):
        differences = compare(variant("app.fresence", ["a.B"]), variant("app.fresence", ["a.B", "a.C"]))
        self.assertEqual(differences, ["only in release: permission uses-permission:a.C"])

    def test_the_dev_package_folds_into_the_release_one_except_the_package_attribute(self):
        dev, release = variant("app.fresence.dev", receivers=["app.fresence.R"]), variant("app.fresence", receivers=["app.fresence.R"])
        self.assertEqual(compare(dev, release), ["only in dev: manifest manifest @package=app.fresence.dev", "only in release: manifest manifest @package=app.fresence"])

    def test_resource_ids_do_not_count(self):
        elements = dict(variant_parity.parse_elements(manifest("app.fresence"), "app.fresence", "app.fresence"))
        self.assertIn(("icon", "@res"), elements["manifest/application"]["attrs"])

    def test_a_receiver_only_dev_has_is_named_with_its_path(self):
        differences = compare(variant("app.fresence", receivers=["app.fresence.DevR"]), variant("app.fresence"))
        self.assertIn("only in dev: manifest manifest/application/receiver:app.fresence.DevR", differences)
        self.assertIn("only in dev: manifest manifest/application/receiver:app.fresence.DevR @exported=0xffffffff", differences)


class ArtifactsTest(unittest.TestCase):
    def test_packages_libs_and_assets_report_both_sides(self):
        dev = variant("app.fresence", packages=["a", "a.devonly"], libs=["lib/arm64-v8a/x.so crc=1"], assets=["assets/f crc=1"])
        release = variant("app.fresence", packages=["a", "a.releaseonly"], libs=["lib/arm64-v8a/x.so crc=2"], assets=["assets/f crc=1"])
        self.assertEqual(
            compare(dev, release),
            [
                "only in dev: package a.devonly",
                "only in release: package a.releaseonly",
                "only in dev: lib lib/arm64-v8a/x.so crc=1",
                "only in release: lib lib/arm64-v8a/x.so crc=2",
            ],
        )

    def test_apkanalyzer_output_keeps_the_packages_of_classes(self):
        text = "P d 1 2 300\tapp.fresence\nC d 1 2 300\tapp.fresence.Main\nM d 1 1 20\tapp.fresence.Main void run()\nC k 0 1 40\tapp.fresence.Other"
        self.assertEqual(variant_parity.parse_packages(text), {"app.fresence"})


class AllowlistTest(unittest.TestCase):
    ALLOW = "package | app.fresence.dev* | source\npermission | uses-permission:a.C* | debug\n"

    def test_an_allowed_difference_is_not_reported(self):
        dev = variant("app.fresence", ["a.C"], packages=["app.fresence.devreport", "a"])
        self.assertEqual(compare(dev, variant("app.fresence", packages=["a"]), self.ALLOW), [])

    def test_an_allow_rule_covers_its_own_kind_only(self):
        dev = variant("app.fresence", packages=["a"], assets=["app.fresence.devasset"])
        release = variant("app.fresence", packages=["a"])
        self.assertEqual(compare(dev, release, self.ALLOW), ["only in dev: asset app.fresence.devasset"])

    def test_a_rule_matching_nothing_is_returned_as_unused(self):
        rules = variant_parity.parse_allow(self.ALLOW)
        _, unused = variant_parity.compare(variant("app.fresence"), variant("app.fresence"), rules)
        self.assertEqual(unused, rules)

    def test_a_malformed_rule_is_refused(self):
        for text in ("package | only two", "thing | a | b", "package | a | "):
            with self.assertRaises(SystemExit, msg=text):
                variant_parity.parse_allow(text)

    def test_comments_and_blank_lines_are_skipped(self):
        self.assertEqual(variant_parity.parse_allow("# note\n\npackage | a | b\n"), [("package", "a", "b")])


class CheckedInAllowlistTest(unittest.TestCase):
    def test_the_allow_file_parses_and_every_rule_has_a_reason(self):
        rules = variant_parity.parse_allow(Path(__file__).with_name("variant-parity.allow").read_text())
        self.assertTrue(rules)
        self.assertTrue(all(len(reason.split()) == 1 for _, _, reason in rules))


if __name__ == "__main__":
    unittest.main()

"""Tests of check-minified-test-references.py: python3 -m unittest discover -s scripts"""
import importlib.util
import os
import unittest

_spec = importlib.util.spec_from_file_location(
    "check", os.path.join(os.path.dirname(os.path.abspath(__file__)), "check-minified-test-references.py"))
check = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(check)

TEST = "com.example.VectorsTest"


def dex(*classes):
    """A dexdump -d excerpt: (descriptor, superclass, [(name, type)], [instruction lines])."""
    lines = []
    for descriptor, superclass, members, code in classes:
        lines += [f"  Class descriptor  : '{descriptor}'", f"  Superclass        : '{superclass}'"]
        for name, type_ in members:
            lines += [f"      name          : '{name}'", f"      type          : '{type_}'"]
        lines += code
    return lines


def call(kind, owner, method, signature):
    return f"0001: 7100 0000 0000 |0000: invoke-{kind} {{v0, v1}}, {owner}.{method}:{signature} // method@0000"


class MissingReferencesTest(unittest.TestCase):

    def missing(self, app, test_code):
        test = dex(("Lcom/example/VectorsTest;", "Ljava/lang/Object;", [], test_code))
        return check.missing_references(dex(*app), test, [TEST])

    def test_a_static_method_declared_in_a_file_part_resolves_through_the_facade(self):
        app = [("Lkotlin/text/StringsKt;", "Lkotlin/text/StringsKt__StringsJVMKt;", [], []),
               ("Lkotlin/text/StringsKt__StringsJVMKt;", "Ljava/lang/Object;", [("endsWith$default", "(Ljava/lang/String;)Z")], [])]
        self.assertEqual([], self.missing(app, [call("static", "Lkotlin/text/StringsKt;", "endsWith$default", "(Ljava/lang/String;)Z")]))

    def test_a_static_method_removed_by_r8_is_missing_even_under_a_framework_superclass(self):
        # CI run 48876718439: the facade was kept, its method was not.
        app = [("Lkotlin/text/StringsKt;", "Ljava/lang/Object;", [], [])]
        missing = self.missing(app, [call("static", "Lkotlin/text/StringsKt;", "endsWith$default", "(Ljava/lang/String;)Z")])
        self.assertEqual(1, len(missing))
        self.assertIn("endsWith$default", missing[0])

    def test_a_virtual_method_may_come_from_a_framework_superclass(self):
        app = [("Lkotlin/Pair;", "Ljava/lang/Object;", [], [])]
        self.assertEqual([], self.missing(app, [call("virtual", "Lkotlin/Pair;", "hashCode", "()I")]))

    def test_a_removed_class_is_missing_and_framework_classes_are_assumed_present(self):
        code = [call("static", "Lkotlin/LazyKt;", "lazy", "()V"), call("static", "Landroid/util/Log;", "d", "()I")]
        missing = self.missing([], code)
        self.assertEqual(1, len(missing))
        self.assertIn("Lkotlin/LazyKt;.lazy", missing[0])


if __name__ == "__main__":
    unittest.main()

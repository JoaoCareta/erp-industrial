import unittest

from ncloc import ncloc


class NclocTest(unittest.TestCase):
    def test_ignores_blank_and_comment_lines(self):
        source = "// a\nval x = 1\n\n/* b\n c */\nfun f() = 2 // d\n"
        self.assertEqual(ncloc(source), 2)


if __name__ == "__main__":
    unittest.main()

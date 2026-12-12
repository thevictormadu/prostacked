import unittest
from catalog import Product, find_product


class CatalogTests(unittest.TestCase):
    def test_existing_product(self):
        product = Product("BOOK", 2000)
        self.assertEqual(product, find_product([product], "BOOK"))

    def test_missing_product_is_explicit(self):
        with self.assertRaises(StopIteration):
            find_product([], "MISSING")

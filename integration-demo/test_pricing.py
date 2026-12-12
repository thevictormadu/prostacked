import unittest
from catalog import Product
from pricing import total_cents


class PricingTests(unittest.TestCase):
    def test_regular_total(self):
        self.assertEqual(4000, total_cents(Product("BOOK", 2000), 2))

    def test_percentage_discount(self):
        self.assertEqual(3600, total_cents(Product("BOOK", 2000), 2, 10))

    def test_negative_quantity_is_rejected(self):
        with self.assertRaises(ValueError):
            total_cents(Product("BOOK", 2000), -1)

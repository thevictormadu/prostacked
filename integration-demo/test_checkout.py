import unittest
from catalog import Product
from checkout import Checkout


class CheckoutTests(unittest.TestCase):
    def test_checkout_total(self):
        checkout = Checkout()
        self.assertEqual(2000, checkout.submit("request-1", Product("BOOK", 2000), 1)["total"])

    def test_retry_returns_existing_order(self):
        checkout = Checkout()
        first = checkout.submit("request-1", Product("BOOK", 2000), 1)
        retry = checkout.submit("request-1", Product("BOOK", 2000), 1)
        self.assertIs(first, retry)
        self.assertEqual(1, len(checkout.orders))

    def test_retry_with_different_order_is_rejected(self):
        checkout = Checkout()
        first = checkout.submit("request-1", Product("BOOK", 2000), 1)

        with self.assertRaises(ValueError):
            checkout.submit("request-1", Product("BOOK", 2000), 2)

        self.assertIs(first, checkout.orders["request-1"])

    def test_order_ids_are_not_reused(self):
        checkout = Checkout()
        first = checkout.submit("request-1", Product("BOOK", 2000), 1)
        del checkout.orders["request-1"]

        second = checkout.submit("request-2", Product("BOOK", 2000), 1)

        self.assertGreater(second["id"], first["id"])

import unittest
from catalog import Product
from checkout import Checkout


class CheckoutTests(unittest.TestCase):
    def test_checkout_total(self):
        checkout = Checkout()
        self.assertEqual(2000, checkout.submit("request-1", Product("BOOK", 2000), 1)["total"])

    def test_retry_keeps_same_order(self):
        checkout = Checkout()
        first = checkout.submit("request-1", Product("BOOK", 2000), 1)
        retry = checkout.submit("request-1", Product("BOOK", 2000), 1)
        self.assertEqual(first["id"], retry["id"])

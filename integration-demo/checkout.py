from catalog import Product
from pricing import total_cents


class Checkout:
    def __init__(self):
        self.orders = {}

    def submit(self, request_id: str, product: Product, quantity: int):
        order = {"id": len(self.orders) + 1, "total": total_cents(product, quantity)}
        self.orders[request_id] = order
        return order

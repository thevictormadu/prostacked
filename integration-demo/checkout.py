from catalog import Product
from pricing import total_cents


class Checkout:
    def __init__(self):
        self.orders = {}
        self._request_details = {}
        self._next_order_id = 1

    def submit(self, request_id: str, product: Product, quantity: int):
        request_details = (product, quantity)
        if request_id in self.orders:
            if self._request_details[request_id] != request_details:
                raise ValueError("request_id was already used for a different order")
            return self.orders[request_id]

        order = {"id": self._next_order_id, "total": total_cents(product, quantity)}
        self.orders[request_id] = order
        self._request_details[request_id] = request_details
        self._next_order_id += 1
        return order

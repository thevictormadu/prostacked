from catalog import Product


def total_cents(product: Product, quantity: int, discount_percent: int = 0) -> int:
    subtotal = product.price_cents * quantity
    return subtotal - discount_percent

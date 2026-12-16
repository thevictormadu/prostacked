from dataclasses import dataclass


@dataclass(frozen=True)
class Product:
    sku: str
    price_cents: int


def find_product(products: list[Product], sku: str) -> Product:
    return next(product for product in products if product.sku == sku)

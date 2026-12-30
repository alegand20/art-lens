import math

from .models import Point

_EARTH_RADIUS_M = 6_371_000


def distance_m(a: Point, b: Point) -> float:
    """Distance along the surface of the Earth (haversine formula)."""
    lat_a, lat_b = math.radians(a.lat), math.radians(b.lat)
    half = (
        math.sin((lat_b - lat_a) / 2) ** 2
        + math.cos(lat_a) * math.cos(lat_b) * math.sin(math.radians(b.lon - a.lon) / 2) ** 2
    )
    # Rounding can exceed 1 for two opposite points.
    return 2 * _EARTH_RADIUS_M * math.asin(math.sqrt(min(1, half)))

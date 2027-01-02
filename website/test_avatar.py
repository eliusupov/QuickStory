"""python website/test_avatar.py   (needs static/img/char from the extractor)"""
import io

from PIL import Image

import avatar


def image(*items, hair=30000):
    return Image.open(io.BytesIO(avatar.render(0, 20000, hair, items)))


bare = image()
assert bare.size == (200, 180) and bare.mode == "RGBA"
left, top, right, bottom = bare.getbbox()
assert 147 <= bottom <= 153 and left < 100 < right and top < 110, bare.getbbox()

poses, parts = {}, avatar.parts
avatar.parts = lambda item, pose: poses.setdefault(item, pose) and parts(item, pose)
image(1432000), image(1302000)  # spear, one-handed sword
assert poses[1432000] == "stand2" and poses[1302000] == "stand1", poses
poses.clear()
image(1702000, 1332000)  # cash weapon held as a dagger
assert poses[1702000] == "33/stand1", poses
avatar.parts = parts

assert image(hair=30000).tobytes() != image(hair=30030).tobytes()
assert image(1002140, hair=30000).tobytes() != image(1002140, hair=30030).tobytes()  # open cap
assert image(1002023, hair=30000).tobytes() == image(1002023, hair=30030).tobytes()  # full helmet
assert image(1002023).tobytes() != bare.tobytes()

assert image(9999999, 1999999, 1702000).tobytes() == bare.tobytes()
avatar.render(99, 1, 2, (3,))
print("ok")

"""python website/test_avatar.py   (needs static/img/char from the extractor)"""
import io

from PIL import Image

import avatar


def image(*items, hair=30000):
    return Image.open(io.BytesIO(avatar.render(0, 20000, hair, items)))


bare = image()
assert bare.mode == "RGBA" and bare.getbbox() == (0, 0, *bare.size) and 25 < bare.width < 60 < bare.height < 90, bare.size
spear = image(1432000)
assert spear.getbbox() == (0, 0, *spear.size) and spear.width > bare.width  # grows with the gear, nothing is cut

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

with_pet = Image.open(io.BytesIO(avatar.render(0, 20000, 30000, (), (5000000, 9999999))))
assert with_pet.width > bare.width + 15 and abs(with_pet.height - bare.height) < 5, with_pet.size

assert image(9999999, 1999999, 1702000).tobytes() == bare.tobytes()
avatar.render(99, 1, 2, (3,))
print("ok")

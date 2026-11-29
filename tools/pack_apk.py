"""把 classes.dex 塞进 aapt2 产出的 APK 里（追加方式，不改动已有条目）。"""
import shutil
import sys
import zipfile

src, dex, dst = sys.argv[1], sys.argv[2], sys.argv[3]
shutil.copyfile(src, dst)
with zipfile.ZipFile(dst, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(dex, "classes.dex")
print("      已写入 classes.dex")

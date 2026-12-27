"""Writes reference results from OpenCV + ONNX Runtime for the Kotlin tests.

usage: make_fixtures.py MODEL_DIR OUT_DIR image [image ...]
Each image gives NAME.rgba.gz (width, height, pixels) and NAME.txt (box, landmarks, liveness, embedding).
"""
import gzip, os, struct, sys
import cv2, numpy as np, onnxruntime as ort

DST = np.array([[38.2946, 51.6963], [73.5318, 51.5014], [56.0252, 71.7366], [41.5493, 92.3655], [70.7299, 92.2041]])

def session(path):
    return ort.InferenceSession(path, providers=["CPUExecutionProvider"])

def run(s, x):
    return s.run(None, {s.get_inputs()[0].name: x})[0][0]

def similarity(src):
    sm, dm = src.mean(0), DST.mean(0)
    s, d = src - sm, DST - dm
    v = (s ** 2).sum()
    a, b = (s * d).sum() / v, (s[:, 0] * d[:, 1] - s[:, 1] * d[:, 0]).sum() / v
    r = np.array([[a, -b], [b, a]])
    return np.hstack([r, (dm - r @ sm)[:, None]])

def liveness_crop(img, box, scale):
    h, w = img.shape[:2]
    x, y, bw, bh = box
    scale = min((h - 1) / bh, (w - 1) / bw, scale)
    nw, nh = bw * scale, bh * scale
    l, t = x + bw / 2 - nw / 2, y + bh / 2 - nh / 2
    r, b = l + nw, t + nh
    if l < 0: r -= l; l = 0
    if t < 0: b -= t; t = 0
    if r > w - 1: l -= r - w + 1; r = w - 1
    if b > h - 1: t -= b - h + 1; b = h - 1
    return cv2.resize(img[int(t):int(b) + 1, int(l):int(r) + 1], (80, 80))

def main():
    models, out, images = sys.argv[1], sys.argv[2], sys.argv[3:]
    sface, near, wide = (session(f"{models}/{n}.onnx") for n in ("sface_w8", "fas_v2", "fas_v1se"))
    for path in images:
        img = cv2.imread(path)
        h, w = img.shape[:2]
        k = min(1, 320 / max(w, h))
        small = cv2.resize(img, (round(w * k), round(h * k)))
        det = cv2.FaceDetectorYN.create(f"{models}/yunet.onnx", "", (small.shape[1], small.shape[0]), 0.7, 0.3)
        f = max(det.detect(small)[1], key=lambda r: r[2] * r[3])[:14] / k
        aligned = cv2.warpAffine(img, similarity(f[4:].reshape(5, 2).astype(float)), (112, 112))
        e = run(sface, aligned[:, :, ::-1].transpose(2, 0, 1)[None].astype(np.float32))
        chw = lambda c: c.transpose(2, 0, 1)[None].astype(np.float32)
        live = (run(near, chw(liveness_crop(img, f[:4], 2.7)))[1] + run(wide, chw(liveness_crop(img, f[:4], 4.0)))[1]) / 2
        name = f"{out}/{os.path.splitext(os.path.basename(path))[0]}"
        rgba = cv2.cvtColor(img, cv2.COLOR_BGR2RGBA)
        with open(name + ".rgba.gz", "wb") as fh:
            fh.write(gzip.compress(struct.pack(">ii", w, h) + rgba.tobytes(), 9, mtime=0))
        with open(name + ".txt", "w") as fh:
            for row in (f[:4], f[4:], [live], e / np.linalg.norm(e)):
                fh.write(" ".join(f"{v:.6f}" for v in row) + "\n")
        print(os.path.basename(path), img.shape, "box", f[:4].round(), "liveness", round(float(live), 3))

main()

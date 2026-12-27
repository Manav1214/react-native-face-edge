# Third-party notices

Model files in `android/src/main/assets/faceedge`:

| File | Source | Licence | Changes |
|---|---|---|---|
| `yunet.onnx` | [YuNet, OpenCV Zoo](https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet) (`face_detection_yunet_2026may.onnx`) | MIT | None |
| `sface_w8.onnx` | [SFace, OpenCV Zoo](https://github.com/opencv/opencv_zoo/tree/main/models/face_recognition_sface) (`face_recognition_sface_2021dec.onnx`) | Apache-2.0 | Weights stored as INT8 |
| `fas_v2.onnx`, `fas_v1se.onnx` | [Silent-Face-Anti-Spoofing, Minivision](https://github.com/minivision-ai/Silent-Face-Anti-Spoofing) (`2.7_80x80_MiniFASNetV2.pth`, `4_0_0_80x80_MiniFASNetV1SE.pth`) | Apache-2.0 | Converted to ONNX, softmax added |
| `fas_texture.onnx` | [Facenox face-antispoof-onnx](https://github.com/facenox/face-antispoof-onnx) (`models/best/98.20/best_model.onnx`) | Apache-2.0 | None |

These licences cover the files. The sources do not fully document their training data, so review this before commercial use.

Libraries installed by Gradle: ONNX Runtime (MIT), AndroidX CameraX (Apache-2.0).

Test fixtures, not included in the npm package: a NASA portrait (public domain) and sample images from Silent-Face-Anti-Spoofing (Apache-2.0).

Licence texts: [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0), [MIT](https://opensource.org/license/mit).

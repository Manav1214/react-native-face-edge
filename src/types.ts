export type PerformanceMode = 'fast' | 'balanced' | 'low-power';

export interface Thresholds {
  /** Lowest similarity accepted when searching a whole group. Default 0.50. */
  identify?: number;
  /** How far the best person must be ahead of the second best. Default 0.06. */
  margin?: number;
  /** Lowest similarity accepted when checking one known person. Default 0.45. */
  verify?: number;
}

/** Your own ONNX recognition model: one NCHW float input, one embedding output. */
export interface CustomModel {
  /** Saved with every enrolment. Change it whenever the model changes. */
  id: string;
  /** File path, `file://` or `content://` URI. */
  path: string;
  /** Square input size. Default 112. */
  inputSize?: number;
  /** Default `rgb`. */
  channelOrder?: 'rgb' | 'bgr';
  /** Input = (pixel - mean) / std, with pixels 0-255. Defaults 0 and 1. */
  mean?: number;
  std?: number;
}

export interface InitializeOptions {
  /** How often frames are analysed. Never changes security checks. Default `balanced`. */
  performanceMode?: PerformanceMode;
  /** Required with `customModel`, because scores differ between models. */
  thresholds?: Thresholds;
  customModel?: CustomModel;
}

export interface InitializeResult {
  /** People ready to be recognised. */
  enrolled: number;
  /** People enrolled with a different model, who must enrol again. */
  needReenroll: number;
  modelId: string;
}

export interface EnrolledUser {
  userId: string;
  groupId: string;
  /** Milliseconds since 1970. */
  enrolledAt: number;
}

export type FaceQuality =
  | 'ok'
  | 'no-face'
  | 'multiple-faces'
  | 'move-closer'
  | 'move-back'
  | 'center-face'
  | 'look-straight'
  | 'more-light'
  | 'less-light'
  | 'hold-still';

export type LivenessPrompt =
  | 'turn-left'
  | 'turn-right'
  | 'look-straight'
  | 'passed'
  | 'failed'
  /** The screen flash was not reflected clearly. It tries again by itself. */
  | 'flash-failed';

export interface EnrollProgress {
  captured: number;
  required: number;
}

export interface EnrollResult {
  userId: string;
  groupId: string;
  samples: number;
}

export interface DuplicateFace {
  /** The person being enrolled. Nothing was saved for them. */
  userId: string;
  /** Who this face already belongs to. */
  existingUserId: string;
  score: number;
}

/**
 * - `matched`: the person was recognised.
 * - `unknown`: nobody enrolled is similar enough. Scanning continues.
 * - `ambiguous`: two people are too close to call. Ask for a worker ID and use `verify` mode.
 * - `spoof`: the face looks like a photo or screen, or the head turn failed.
 */
export type FaceResult =
  | { status: 'matched'; userId: string; score: number }
  | { status: 'ambiguous'; candidates: string[]; score: number }
  | { status: 'unknown'; score: number }
  | { status: 'spoof'; score: number };

export type FaceEdgeErrorCode =
  | 'camera-permission'
  | 'camera-unavailable'
  | 'processing-failed'
  | 'storage-failed'
  | 'not-enrolled'
  | 'timeout'
  | (string & {});

export interface FaceEdgeCameraError {
  code: FaceEdgeErrorCode;
  message: string;
}

export interface Diagnostics {
  enrolled: number;
  modelId: string;
  /** Frames analysed since `initialize()`. */
  frames: number;
  averageMs: Record<
    'detect' | 'align' | 'liveness' | 'embed' | 'match',
    number
  >;
  /** Last 20 screen flash checks, newest last. `gain` is the strength of the reflection. */
  recentFlashes: {
    passed: boolean;
    correlation: number;
    gain: number;
    similarity: number;
  }[];
  /** How many frames ended with each quality result. */
  quality: Record<FaceQuality, number>;
}

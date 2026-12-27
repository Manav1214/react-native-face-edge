import { Platform, View, type ViewProps } from 'react-native';
import { DEFAULT_GROUP } from './FaceEdge';
import FaceEdgeView from './FaceEdgeViewNativeComponent';
import type {
  DuplicateFace,
  EnrollProgress,
  EnrollResult,
  FaceEdgeCameraError,
  FaceQuality,
  FaceResult,
  LivenessPrompt,
} from './types';

interface BaseProps extends ViewProps {
  /** Site or shift. Only people enrolled in this group are searched. */
  groupId?: string;
  /** `passive` (default) checks for photos and screens; `active` also asks for a head turn. */
  liveness?: 'off' | 'passive' | 'active';
  /**
   * Off by default. Flashes random colours on the screen before a match or enrolment counts, and
   * checks that the face reflects them. Adds about 2 seconds. Use the front camera, out of direct sun.
   */
  screenFlash?: boolean;
  facing?: 'front' | 'back';
  /** Stop with a `timeout` error after this long. 0 (default) means never. */
  timeoutMs?: number;
  /** Change this number to start again, for example after a finished enrolment. */
  resetKey?: number;
  onQuality?: (quality: FaceQuality) => void;
  onLivenessPrompt?: (prompt: LivenessPrompt) => void;
  onError?: (error: FaceEdgeCameraError) => void;
}

interface IdleProps {
  mode: 'idle';
}

interface EnrollProps {
  mode: 'enroll';
  userId: string;
  /** Good frames to collect, 3-10. Default 5. */
  samples?: number;
  /** Save even if this face already belongs to someone else. */
  allowDuplicate?: boolean;
  onEnrollProgress?: (progress: EnrollProgress) => void;
  onEnrolled?: (result: EnrollResult) => void;
  onDuplicate?: (duplicate: DuplicateFace) => void;
}

interface IdentifyProps {
  mode: 'identify';
  /** Do not report the same person again within this time. Default 30000. */
  cooldownMs?: number;
  onResult: (result: FaceResult) => void;
}

interface VerifyProps {
  mode: 'verify';
  userId: string;
  onResult: (result: FaceResult) => void;
}

export type FaceEdgeCameraProps = BaseProps &
  (IdleProps | EnrollProps | IdentifyProps | VerifyProps);

type RawResult = Readonly<{
  status: string;
  userId: string;
  score: number;
  candidates: ReadonlyArray<string>;
}>;

export function toFaceResult(raw: RawResult): FaceResult {
  const { score } = raw;
  switch (raw.status) {
    case 'matched':
      return { status: 'matched', userId: raw.userId, score };
    case 'ambiguous':
      return { status: 'ambiguous', candidates: [...raw.candidates], score };
    case 'spoof':
      return { status: 'spoof', score };
    default:
      return { status: 'unknown', score };
  }
}

/** Camera preview that enrols or recognises people by itself. */
export function FaceEdgeCamera(props: FaceEdgeCameraProps) {
  const {
    mode,
    groupId = DEFAULT_GROUP,
    liveness = 'passive',
    facing = 'front',
    screenFlash = false,
    timeoutMs = 0,
    resetKey = 0,
    onQuality,
    onLivenessPrompt,
    onError,
    ...rest
  } = props;
  const {
    userId,
    samples,
    allowDuplicate,
    cooldownMs,
    onEnrollProgress,
    onEnrolled,
    onDuplicate,
    onResult,
    ...viewProps
  } = rest as ViewProps &
    Partial<Omit<EnrollProps, 'mode'>> &
    Partial<Omit<IdentifyProps, 'mode'>>;

  if ((mode === 'enroll' || mode === 'verify') && !userId?.trim()) {
    throw new Error(`FaceEdgeCamera: userId is required in "${mode}" mode`);
  }
  if (Platform.OS !== 'android') return <View {...viewProps} />;

  return (
    <FaceEdgeView
      {...viewProps}
      mode={mode}
      groupId={groupId}
      userId={userId}
      liveness={liveness}
      facing={facing}
      screenFlash={screenFlash}
      samples={samples ?? 5}
      allowDuplicate={allowDuplicate ?? false}
      cooldownMs={cooldownMs ?? 30000}
      timeoutMs={timeoutMs}
      resetKey={resetKey}
      onFaceQuality={(e) => onQuality?.(e.nativeEvent.quality as FaceQuality)}
      onLivenessPrompt={(e) =>
        onLivenessPrompt?.(e.nativeEvent.prompt as LivenessPrompt)
      }
      onEnrollProgress={({ nativeEvent: { captured, required } }) =>
        onEnrollProgress?.({ captured, required })
      }
      onEnrolled={({ nativeEvent: n }) =>
        onEnrolled?.({
          userId: n.userId,
          groupId: n.groupId,
          samples: n.samples,
        })
      }
      onFaceDuplicate={({ nativeEvent: n }) =>
        onDuplicate?.({
          userId: n.userId,
          existingUserId: n.existingUserId,
          score: n.score,
        })
      }
      onFaceResult={(e) => {
        const result = toFaceResult(e.nativeEvent);
        // Enrolment has no result callback, and a silent rejection would look frozen.
        if (mode === 'enroll' && result.status === 'spoof') {
          onLivenessPrompt?.('failed');
        } else {
          onResult?.(result);
        }
      }}
      onFaceError={({ nativeEvent: { code, message } }) =>
        onError?.({ code, message })
      }
    />
  );
}

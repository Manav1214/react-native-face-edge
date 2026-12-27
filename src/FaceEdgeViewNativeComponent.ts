import { codegenNativeComponent, type ViewProps } from 'react-native';
import type {
  DirectEventHandler,
  Double,
  Int32,
  WithDefault,
} from 'react-native/Libraries/Types/CodegenTypes';

type QualityEvent = Readonly<{ quality: string }>;
type PromptEvent = Readonly<{ prompt: string }>;
type ProgressEvent = Readonly<{ captured: Int32; required: Int32 }>;
type EnrolledEvent = Readonly<{
  userId: string;
  groupId: string;
  samples: Int32;
}>;
type DuplicateEvent = Readonly<{
  userId: string;
  existingUserId: string;
  score: Double;
}>;
type ResultEvent = Readonly<{
  status: string;
  userId: string;
  score: Double;
  candidates: string[];
}>;
type ErrorEvent = Readonly<{ code: string; message: string }>;

export interface NativeProps extends ViewProps {
  mode?: string;
  groupId?: string;
  userId?: string;
  liveness?: string;
  facing?: string;
  samples?: WithDefault<Int32, 5>;
  allowDuplicate?: WithDefault<boolean, false>;
  screenFlash?: WithDefault<boolean, false>;
  cooldownMs?: WithDefault<Int32, 30000>;
  timeoutMs?: WithDefault<Int32, 0>;
  resetKey?: WithDefault<Int32, 0>;
  onFaceQuality?: DirectEventHandler<QualityEvent>;
  onLivenessPrompt?: DirectEventHandler<PromptEvent>;
  onEnrollProgress?: DirectEventHandler<ProgressEvent>;
  onEnrolled?: DirectEventHandler<EnrolledEvent>;
  onFaceDuplicate?: DirectEventHandler<DuplicateEvent>;
  onFaceResult?: DirectEventHandler<ResultEvent>;
  onFaceError?: DirectEventHandler<ErrorEvent>;
}

export default codegenNativeComponent<NativeProps>('FaceEdgeView');

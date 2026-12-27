// Codegen reads these names from this path on every React Native version since 0.76, but newer
// versions no longer publish types for it. This gives TypeScript the same definitions.
declare module 'react-native/Libraries/Types/CodegenTypes' {
  import type { NativeSyntheticEvent } from 'react-native';

  export type Double = number;
  export type Int32 = number;
  export type UnsafeObject = object;
  // eslint-disable-next-line @typescript-eslint/no-unused-vars
  export type WithDefault<T, _Default> = T | null | undefined;
  export type DirectEventHandler<T> = (event: NativeSyntheticEvent<T>) => void;
}

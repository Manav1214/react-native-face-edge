import { TurboModuleRegistry, type TurboModule } from 'react-native';
import type { UnsafeObject } from 'react-native/Libraries/Types/CodegenTypes';

export interface Spec extends TurboModule {
  initialize(options: UnsafeObject): Promise<UnsafeObject>;
  release(): Promise<void>;
  isEnrolled(userId: string, groupId: string): Promise<boolean>;
  listUsers(groupId: string | null): Promise<UnsafeObject[]>;
  deleteUser(userId: string, groupId: string): Promise<boolean>;
  clearAll(): Promise<void>;
  exportTemplates(passphrase: string): Promise<string>;
  importTemplates(path: string, passphrase: string): Promise<number>;
  getDiagnostics(): Promise<UnsafeObject>;
}

export default TurboModuleRegistry.get<Spec>('FaceEdge');

import { PermissionsAndroid, Platform } from 'react-native';
import NativeFaceEdge from './NativeFaceEdge';
import type {
  Diagnostics,
  EnrolledUser,
  InitializeOptions,
  InitializeResult,
} from './types';

export const DEFAULT_GROUP = 'default';

function native() {
  if (!NativeFaceEdge) {
    throw new Error(
      Platform.OS === 'android'
        ? 'react-native-face-edge is not linked. Rebuild the app after installing it, and make sure the New Architecture is enabled.'
        : `react-native-face-edge does not support ${Platform.OS} yet.`
    );
  }
  return NativeFaceEdge;
}

function requireId(value: string, name: string) {
  if (typeof value !== 'string' || value.trim() === '') {
    throw new Error(`${name} must be a non-empty string`);
  }
  return value;
}

/** Loads the models and enrolled people. Call once at startup, before showing the camera. */
async function initialize(
  options: InitializeOptions = {}
): Promise<InitializeResult> {
  return (await native().initialize(options)) as InitializeResult;
}

/** Frees the models. Enrolments stay on the device. */
async function release(): Promise<void> {
  await native().release();
}

async function isEnrolled(
  userId: string,
  groupId: string = DEFAULT_GROUP
): Promise<boolean> {
  return native().isEnrolled(requireId(userId, 'userId'), groupId);
}

/** Lists enrolled people, in one group or in all of them. */
async function listUsers(groupId?: string): Promise<EnrolledUser[]> {
  return (await native().listUsers(groupId ?? null)) as EnrolledUser[];
}

/** Resolves to false when the person was not enrolled. */
async function deleteUser(
  userId: string,
  groupId: string = DEFAULT_GROUP
): Promise<boolean> {
  return native().deleteUser(requireId(userId, 'userId'), groupId);
}

/** Permanently deletes every enrolment and the encryption keys. */
async function clearAll(): Promise<void> {
  await native().clearAll();
}

/**
 * Writes all enrolments to a passphrase-protected file and resolves to its path. The file is in the
 * app's cache folder: move or share it, then delete it.
 */
async function exportTemplates(passphrase: string): Promise<string> {
  return native().exportTemplates(passphrase);
}

/** Adds enrolments from an export file, replacing people with the same id. Resolves to the count. */
async function importTemplates(
  path: string,
  passphrase: string
): Promise<number> {
  return native().importTemplates(requireId(path, 'path'), passphrase);
}

async function getDiagnostics(): Promise<Diagnostics> {
  return (await native().getDiagnostics()) as Diagnostics;
}

/** Shows the system camera prompt if needed. Resolves to true when the camera can be used. */
async function requestCameraPermission(): Promise<boolean> {
  if (Platform.OS !== 'android') return false;
  const result = await PermissionsAndroid.request(
    PermissionsAndroid.PERMISSIONS.CAMERA
  );
  return result === PermissionsAndroid.RESULTS.GRANTED;
}

export const FaceEdge = {
  initialize,
  release,
  isEnrolled,
  listUsers,
  deleteUser,
  clearAll,
  exportTemplates,
  importTemplates,
  getDiagnostics,
  requestCameraPermission,
};

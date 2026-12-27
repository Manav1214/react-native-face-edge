import { FaceEdgeCamera, toFaceResult } from '../FaceEdgeCamera';
import { FaceEdge } from '../FaceEdge';

const mockNative = {
  initialize: jest.fn(async () => ({
    enrolled: 2,
    needReenroll: 0,
    modelId: 'm',
  })),
  isEnrolled: jest.fn(async () => true),
  listUsers: jest.fn(async () => []),
  deleteUser: jest.fn(async () => true),
  importTemplates: jest.fn(async () => 3),
};

jest.mock('../NativeFaceEdge', () => ({
  __esModule: true,
  get default() {
    return mockNative;
  },
}));

test('fills in defaults for native calls', async () => {
  await expect(FaceEdge.initialize()).resolves.toMatchObject({ enrolled: 2 });
  expect(mockNative.initialize).toHaveBeenCalledWith({});
  await FaceEdge.isEnrolled('w1');
  expect(mockNative.isEnrolled).toHaveBeenCalledWith('w1', 'default');
  await FaceEdge.listUsers();
  expect(mockNative.listUsers).toHaveBeenCalledWith(null);
});

test('rejects empty ids', async () => {
  await expect(FaceEdge.deleteUser(' ')).rejects.toThrow('userId');
  await expect(FaceEdge.importTemplates('', 'x')).rejects.toThrow('path');
  expect(() => FaceEdgeCamera({ mode: 'enroll', userId: '' })).toThrow(
    'userId is required'
  );
});

test('only a match carries a user id', () => {
  const raw = { userId: 'w1', score: 0.6, candidates: ['a', 'b'] };
  expect(toFaceResult({ ...raw, status: 'matched' })).toEqual({
    status: 'matched',
    userId: 'w1',
    score: 0.6,
  });
  expect(toFaceResult({ ...raw, status: 'ambiguous' })).toEqual({
    status: 'ambiguous',
    candidates: ['a', 'b'],
    score: 0.6,
  });
  expect(toFaceResult({ ...raw, status: 'spoof' })).not.toHaveProperty(
    'userId'
  );
  expect(toFaceResult({ ...raw, status: 'something-new' }).status).toBe(
    'unknown'
  );
});

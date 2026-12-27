# react-native-face-edge

Fast, offline face enrolment and identification for React Native. Built for shared attendance devices: people walk up, look at the camera and are recognised.

- **Offline.** Detection, liveness and recognition run on the device. No server, no internet.
- **Hands-free.** Judges a live stream and skips bad frames, so nobody retakes photos.
- **1:N and 1:1.** Find who someone is, or check that they are who they claim to be.
- **Photo and screen checks**, with an optional random head turn.
- **Encrypted.** Only numeric face templates are stored. Photos are never saved.

> **Beta, Android only.** iOS is planned with the same API. Default thresholds come from public test photos. Test with your own people, phones and lighting before relying on them.

## Requirements

React Native 0.76+ with the New Architecture, Android 7.0+ (API 24). Expo needs a development build; Expo Go will not work.

## Install

```sh
npm install react-native-face-edge
```

Rebuild the app afterwards. The camera permission is added to your manifest automatically.

## Use

```tsx
import { FaceEdge, FaceEdgeCamera } from 'react-native-face-edge';

// Once, at startup
await FaceEdge.requestCameraPermission();
await FaceEdge.initialize();

// Enrol
<FaceEdgeCamera
  style={{ flex: 1 }}
  mode="enroll"
  userId="EMP001"
  groupId="site-12"
  onQuality={(q) => setHint(q)} // 'move-closer', 'more-light', ...
  onEnrollProgress={({ captured, required }) => setProgress(captured / required)}
  onEnrolled={({ userId }) => done(userId)}
  onDuplicate={({ existingUserId }) => alert(`Already enrolled as ${existingUserId}`)}
/>

// Attendance: stays open all day
<FaceEdgeCamera
  style={{ flex: 1 }}
  mode="identify"
  groupId="site-12"
  onResult={(r) => {
    if (r.status === 'matched') saveAttendance(r.userId);
    if (r.status === 'ambiguous') askForWorkerId(r.candidates);
  }}
/>
```

Your app decides what check-in and check-out mean, who may enrol or delete people, and how records reach your server.

## `<FaceEdgeCamera>`

| Prop | Default | Meaning |
|---|---|---|
| `mode` | | `idle`, `enroll`, `identify` or `verify` |
| `userId` | | Required for `enroll` and `verify` |
| `groupId` | `default` | Site or shift. Only this group is searched |
| `liveness` | `passive` | `off`, `passive`, or `active` (adds a head turn) |
| `screenFlash` | `false` | Flash random colours before a match or enrolment counts, and check that the face reflects them |
| `facing` | `front` | `front` or `back` |
| `cooldownMs` | `30000` | `identify`: do not report the same person again within this time |
| `samples` | `5` | `enroll`: good frames to collect, 3-10 |
| `allowDuplicate` | `false` | `enroll`: save a face that already belongs to someone else |
| `timeoutMs` | `0` | Stop with a `timeout` error; `0` means never |
| `resetKey` | `0` | Change it to start again |

Events: `onQuality`, `onLivenessPrompt`, `onEnrollProgress`, `onEnrolled`, `onDuplicate`, `onResult`, `onError`. `enroll` and `verify` stop when finished; `identify` keeps going.

## `FaceEdge`

| Function | Purpose |
|---|---|
| `initialize(options?)` | Load models and enrolments. Options: `performanceMode`, `thresholds`, `customModel` |
| `release()` | Free memory |
| `isEnrolled(userId, groupId?)`, `listUsers(groupId?)` | Look people up |
| `deleteUser(userId, groupId?)`, `clearAll()` | Delete for good |
| `exportTemplates(passphrase)`, `importTemplates(path, passphrase)` | Move enrolments to another device |
| `getDiagnostics()` | Time per stage and why frames were skipped |
| `requestCameraPermission()` | Ask for the camera |

## How many people?

There is no fixed limit and search stays fast. Accuracy is the real constraint: each extra person in a group is another chance of a wrong match. Use one `groupId` per site or shift, and keep groups as small as practical.

When two people score too closely the result is `ambiguous`. Ask for a worker ID and use `verify`.

`thresholds` are similarity scores, not percentages. Raising `identify` gives fewer wrong matches and more `unknown` results.

## Security and privacy

- Templates are encrypted with AES-256-GCM. The key is protected by Android Keystore and left out of backups. User and group IDs are not encrypted, so do not put personal details in them.
- Liveness reduces cheating with photos and screens but cannot stop every attack. Keep a supervisor fallback.
- `screenFlash` adds a second check against photos and videos on screens. It takes about 2 seconds, uses the front camera, and does not work in direct sunlight, where nobody will pass: use `liveness="active"` there. Paper also reflects light, so it does not stop printed photos by itself. Warn people who are sensitive to flashing lights.
- A modified phone can send false results. Your server should not trust `matched` without its own checks.
- Face templates are biometric data. Get consent, offer another way to record attendance, delete people who leave, and follow local law, such as India's DPDP Act or the GDPR.

## Your own model

```ts
await FaceEdge.initialize({
  customModel: { id: 'my-model-1', path: '/path/model.onnx', inputSize: 112, mean: 127.5, std: 127.5 },
  thresholds: { identify: 0.45, margin: 0.05, verify: 0.4 },
});
```

People enrolled with another model are not matched; `needReenroll` tells you how many there are.

## Licence

MIT. Bundled models have their own licences: see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

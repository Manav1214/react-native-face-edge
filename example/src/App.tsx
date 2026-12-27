import { useCallback, useEffect, useState } from 'react';
import {
  Alert,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import {
  FaceEdge,
  FaceEdgeCamera,
  type Diagnostics,
  type EnrolledUser,
  type FaceQuality,
  type FaceResult,
  type LivenessPrompt,
} from 'react-native-face-edge';

const GROUP = 'demo-site';

const HINTS: Record<FaceQuality, string> = {
  'ok': 'Hold on…',
  'no-face': 'Stand in front of the camera',
  'multiple-faces': 'One person at a time',
  'move-closer': 'Move closer',
  'move-back': 'Move back a little',
  'center-face': 'Centre your face',
  'look-straight': 'Look at the camera',
  'more-light': 'More light needed',
  'less-light': 'Too bright, move to shade',
  'hold-still': 'Hold still',
};

const PROMPTS: Record<LivenessPrompt, string> = {
  'turn-left': 'Turn your head to your left',
  'turn-right': 'Turn your head to your right',
  'look-straight': 'Now look at the camera',
  'passed': 'Thank you',
  'failed': 'Try again',
  'flash-failed': 'Not clear. Move closer or into shade',
};

type Tab = 'kiosk' | 'enroll' | 'people' | 'stats';
const TABS: Tab[] = ['kiosk', 'enroll', 'people', 'stats'];

export default function App() {
  const [ready, setReady] = useState(false);
  const [problem, setProblem] = useState('');
  const [tab, setTab] = useState<Tab>('kiosk');

  useEffect(() => {
    (async () => {
      const allowed = await FaceEdge.requestCameraPermission();
      if (!allowed) return setProblem('Camera permission is needed');
      const started = Date.now();
      const info = await FaceEdge.initialize();
      console.log(`Ready in ${Date.now() - started} ms`, info);
      setReady(true);
    })().catch((e) => setProblem(`${e.code ?? ''} ${e.message}`));
  }, []);

  return (
    <View style={styles.screen}>
      <View style={styles.tabs}>
        {TABS.map((t) => (
          <Pressable key={t} onPress={() => setTab(t)} style={styles.tab}>
            <Text style={[styles.tabText, t === tab && styles.tabActive]}>
              {t}
            </Text>
          </Pressable>
        ))}
      </View>
      {!ready && <Text style={styles.status}>{problem || 'Loading…'}</Text>}
      {ready && tab === 'kiosk' && <Kiosk />}
      {ready && tab === 'enroll' && <Enroll />}
      {ready && tab === 'people' && <People />}
      {ready && tab === 'stats' && <Stats />}
    </View>
  );
}

function describe(r: FaceResult): string {
  switch (r.status) {
    case 'matched':
      return `✅ ${r.userId}  (${r.score.toFixed(2)})`;
    case 'ambiguous':
      return `Not sure: ${r.candidates.join(' or ')}`;
    case 'spoof':
      return '⛔ Photo or screen detected';
    case 'unknown':
      return `Not recognised (${r.score.toFixed(2)})`;
  }
}

function Kiosk() {
  const [hint, setHint] = useState('');
  const [active, setActive] = useState(false);
  const [flash, setFlash] = useState(true);
  const [log, setLog] = useState<string[]>([]);
  return (
    <>
      <FaceEdgeCamera
        style={styles.camera}
        mode="identify"
        groupId={GROUP}
        liveness={active ? 'active' : 'passive'}
        screenFlash={flash}
        cooldownMs={5000}
        onQuality={(q) => setHint(HINTS[q])}
        onLivenessPrompt={(p) => setHint(PROMPTS[p])}
        onResult={(r) => {
          console.log('result', JSON.stringify(r));
          const line = `${new Date().toLocaleTimeString()}  ${describe(r)}`;
          setLog((l) => [line, ...l].slice(0, 6));
        }}
        onError={(e) => setHint(`${e.code}: ${e.message}`)}
      />
      <Text style={styles.status}>{hint}</Text>
      <Button
        title={`Head turn check: ${active ? 'on' : 'off'}`}
        onPress={() => setActive(!active)}
      />
      <Button
        title={`Screen flash check: ${flash ? 'on' : 'off'}`}
        onPress={() => setFlash(!flash)}
      />
      {log.map((l) => (
        <Text key={l} style={styles.row}>
          {l}
        </Text>
      ))}
    </>
  );
}

function Enroll() {
  const [name, setName] = useState('');
  const [running, setRunning] = useState(false);
  const [text, setText] = useState('Type a name, then start');
  const [startedAt, setStartedAt] = useState(0);
  const finish = (message: string) => {
    setRunning(false);
    setText(message);
  };
  return (
    <>
      {running ? (
        <FaceEdgeCamera
          style={styles.camera}
          mode="enroll"
          userId={name.trim()}
          groupId={GROUP}
          timeoutMs={30000}
          screenFlash
          onQuality={(q) => setText(HINTS[q])}
          onLivenessPrompt={(p) =>
            setText(
              p === 'failed' ? 'Looks like a photo. Trying again' : PROMPTS[p]
            )
          }
          onEnrollProgress={(p) => setText(`${p.captured} / ${p.required}`)}
          onEnrolled={(r) => {
            const seconds = ((Date.now() - startedAt) / 1000).toFixed(1);
            console.log('enrolled', r.userId, seconds);
            finish(`✅ ${r.userId} enrolled in ${seconds} s`);
          }}
          onDuplicate={(d) =>
            finish(`This face is already enrolled as ${d.existingUserId}`)
          }
          onError={(e) => finish(`${e.code}: ${e.message}`)}
        />
      ) : (
        <TextInput
          style={styles.input}
          value={name}
          onChangeText={setName}
          placeholder="Worker name or ID"
          placeholderTextColor="#888"
        />
      )}
      <Text style={styles.status}>{text}</Text>
      <Button
        title={running ? 'Cancel' : 'Start'}
        onPress={() => {
          if (running) return finish('Cancelled');
          if (!name.trim()) return setText('Type a name first');
          setStartedAt(Date.now());
          setRunning(true);
        }}
      />
    </>
  );
}

function People() {
  const [users, setUsers] = useState<EnrolledUser[]>([]);
  const refresh = useCallback(() => {
    FaceEdge.listUsers(GROUP).then(setUsers, (e) => Alert.alert(e.message));
  }, []);
  useEffect(refresh, [refresh]);
  return (
    <ScrollView>
      {users.length === 0 && <Text style={styles.status}>Nobody enrolled</Text>}
      {users.map((u) => (
        <View key={u.userId} style={styles.person}>
          <Text style={styles.row}>{u.userId}</Text>
          <Button
            title="Delete"
            onPress={() => FaceEdge.deleteUser(u.userId, GROUP).then(refresh)}
          />
        </View>
      ))}
    </ScrollView>
  );
}

function Stats() {
  const [d, setD] = useState<Diagnostics>();
  useEffect(() => {
    FaceEdge.getDiagnostics().then((x) => {
      console.log('diagnostics', JSON.stringify(x));
      setD(x);
    });
  }, []);
  const flashes = d?.recentFlashes
    .map(
      (f) =>
        `flash ${f.passed ? 'PASS' : 'FAIL'}  match ${f.correlation.toFixed(2)}  strength ${f.gain.toFixed(3)}  same ${f.similarity.toFixed(2)}`
    )
    .join('\n');
  return (
    <ScrollView>
      <Text style={styles.row}>{flashes}</Text>
      <Text style={styles.row}>{JSON.stringify(d, null, 2)}</Text>
    </ScrollView>
  );
}

function Button({ title, onPress }: { title: string; onPress: () => void }) {
  return (
    <Pressable style={styles.button} onPress={onPress}>
      <Text style={styles.buttonText}>{title}</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  screen: { flex: 1, paddingTop: 48, backgroundColor: '#101418' },
  tabs: { flexDirection: 'row' },
  tab: { flex: 1, padding: 12, alignItems: 'center' },
  tabText: { color: '#9aa4ad', fontSize: 16 },
  tabActive: { color: '#fff', fontWeight: 'bold' },
  camera: { height: 420, marginHorizontal: 16 },
  status: { color: '#fff', fontSize: 20, textAlign: 'center', margin: 14 },
  row: { color: '#dde3e8', fontSize: 15, marginHorizontal: 16, marginTop: 6 },
  person: { flexDirection: 'row', justifyContent: 'space-between' },
  input: {
    color: '#fff',
    borderColor: '#555',
    borderWidth: 1,
    margin: 16,
    padding: 12,
    fontSize: 18,
  },
  button: {
    backgroundColor: '#1f6f78',
    padding: 12,
    marginHorizontal: 16,
    marginVertical: 6,
    borderRadius: 6,
    alignItems: 'center',
  },
  buttonText: { color: '#fff', fontSize: 16 },
});

import { PGlite } from '@electric-sql/pglite';
import fs from 'node:fs';

const db = new PGlite();
const schema = fs.readFileSync(process.argv[2], 'utf8');

// --- Minimal Supabase stand-ins ---
await db.exec(`
  create role anon nologin;
  create role authenticated nologin;
  grant usage on schema public to anon, authenticated;
  -- mimic Supabase default privileges
  alter default privileges in schema public grant all on tables to anon, authenticated;
  alter default privileges in schema public grant execute on functions to anon, authenticated;
  create schema auth;
  grant usage on schema auth to anon, authenticated;
  create table auth.users (id uuid primary key, email text);
  create function auth.uid() returns uuid language sql stable as
    $$ select nullif(current_setting('request.jwt.sub', true), '')::uuid $$;
  grant execute on function auth.uid() to anon, authenticated;
  insert into auth.users values
    ('11111111-1111-1111-1111-111111111111', 'mentor@college.edu'),
    ('22222222-2222-2222-2222-222222222222', 'other@college.edu');
`);

await db.exec(schema);
await db.exec(schema); // idempotent re-run

let pass = 0, fail = 0;
const ok = (cond, msg) => { if (cond) { pass++; console.log('  ok   ', msg); } else { fail++; console.log('  FAIL ', msg); } };
async function expectError(sql, params, code, msg) {
  try { await db.query(sql, params); ok(false, msg + ' (no error)'); }
  catch (e) { ok(String(e.message).includes(code), `${msg} -> ${e.message}`); }
}
const asRole = async (role, sub) => {
  await db.exec(`reset role; select set_config('request.jwt.sub', '${sub ?? ''}', false); set role ${role};`);
};
const asOwner = () => db.exec(`reset role;`);

const H = (c) => c.repeat(64).slice(0, 64);
const DEV_A = H('a'), DEV_B = H('b'), DEV_C = H('c');

console.log('Setup');
const r = await db.query(`select public.setup_group('Block A', 'blocka25', 'MENTOR@college.edu') as m`);
ok(r.rows[0].m.includes('BLOCKA25'), 'setup_group creates group + mentor: ' + r.rows[0].m);
await db.query(`select public.setup_group('Block B', 'BLOCKB25', 'other@college.edu')`);
await expectError(`select public.setup_group('X','X1','nobody@x.com')`, [], 'No login found', 'setup_group rejects unknown mentor');

console.log('Phone (anon) permissions');
await asRole('anon');
await expectError(`select public.setup_group('Y','Y1','mentor@college.edu')`, [], 'permission denied', 'anon cannot run setup_group');
await expectError(`select * from public.participants`, [], 'permission denied', 'anon cannot read participants');
await expectError(`select * from public.daily_usage`, [], 'permission denied', 'anon cannot read usage');
await expectError(`select * from public.device_secrets`, [], 'permission denied', 'anon cannot read tokens');
await expectError(`insert into public.daily_usage(participant_id, day, screen_time_sec) values (gen_random_uuid(), current_date, 5)`, [], 'permission denied', 'anon cannot write tables directly');

console.log('Registration rules');
const reg = (code, name, roll, dev, src = 'drm') =>
  db.query(`select public.register_device($1,$2,$3,$4,$5,'Pixel 7','14','1.0') as r`, [code, name, roll, dev, src]).then(x => x.rows[0].r);
ok((await db.query(`select public.register_device('WRONG','Asha','R1',$1) as r`, [DEV_A])).rows[0].r.error === 'INVALID_CODE', 'wrong join code rejected (returned as error)');
await expectError(`select public.register_device('BLOCKA25','Asha','R1','abc')`, [], 'BAD_DEVICE_ID', 'malformed device id rejected');
await expectError(`select public.register_device('BLOCKA25','A','R1',$1)`, [DEV_A], 'BAD_NAME', 'too-short name rejected');
const a1 = await reg(' blocka25 ', 'Asha Kumari', 'cs101', DEV_A);
ok(a1.token && a1.token.length === 64 && a1.roll_no === 'CS101' && a1.relinked === false, 'student A registers (code case/space-insensitive, roll uppercased)');
await expectError(`select public.register_device('BLOCKA25','Ravi','CS102',$1)`, [DEV_A], 'DEVICE_ALREADY_REGISTERED', 'same phone, different student -> rejected (covers 2nd user profile, same DRM id)');
await expectError(`select public.register_device('BLOCKB25','Asha','CS101',$1)`, [DEV_A], 'DEVICE_ALREADY_REGISTERED', 'same phone, other group -> rejected');
await expectError(`select public.register_device('BLOCKA25','Asha 2nd phone','CS101',$1)`, [DEV_B], 'ROLL_ALREADY_REGISTERED', 'same roll no on a second phone -> rejected');
const a2 = await reg('BLOCKA25', 'whatever', 'CS101', DEV_A);
ok(a2.relinked === true && a2.participant_id === a1.participant_id && a2.token !== a1.token && a2.full_name === 'Asha Kumari', 'reinstall on same phone re-links, rotates token, keeps name');
const b1 = await reg('BLOCKA25', 'Ravi Singh', 'CS102', DEV_B, 'android_id');
ok(b1.relinked === false, 'student B registers on own phone');
const c1 = await reg('BLOCKB25', 'Meera', 'EE201', DEV_C);

console.log('Uploads');
const up = (tok, dev, days) => db.query(`select public.upload_usage($1,$2,$3::jsonb,'1.0') as r`, [tok, dev, JSON.stringify(days)]).then(x => x.rows[0].r);
const today = (await db.query(`select current_date::text d`)).rows[0].d;
const yday = (await db.query(`select (current_date-1)::text d`)).rows[0].d;
const apps = Array.from({ length: 30 }, (_, i) => ({ pkg: 'p' + i, name: 'App ' + i, sec: 100 * (30 - i), opens: i }));
await expectError(`select public.upload_usage($1,$2,'[]'::jsonb)`, [a1.token, DEV_A], 'INVALID_TOKEN', 'old token stops working after re-link');
await expectError(`select public.upload_usage($1,$2,'[]'::jsonb)`, [a2.token, DEV_B], 'DEVICE_MISMATCH', 'token copied to another phone -> rejected');
let res = await up(a2.token, DEV_A, [
  { day: yday, screen_time_sec: 18000, unlocks: 90, night_sec: 1200, apps },
  { day: today, screen_time_sec: 3600, unlocks: 20, night_sec: 0, apps: apps.slice(0, 3) },
  { day: '2020-01-01', screen_time_sec: 100 },
  { day: today, screen_time_sec: 999999 }  // clamped to 86400
]);
ok(res.saved === 3, 'upload saves valid days, skips very old day: ' + JSON.stringify(res));
await asOwner();
let rows = (await db.query(`select day::text, screen_time_sec, unlocks, jsonb_array_length(apps) n from daily_usage where participant_id=$1 order by day`, [a2.participant_id])).rows;
ok(rows.length === 2 && rows[1].screen_time_sec === 86400, 'impossible value clamped to 24h');
ok(rows[0].n === 20, 'app list capped at 20');
await asRole('anon');
await up(a2.token, DEV_A, [{ day: yday, screen_time_sec: 500, unlocks: 1, apps: [] }]);
await asOwner();
rows = (await db.query(`select screen_time_sec from daily_usage where participant_id=$1 and day=$2`, [a2.participant_id, yday])).rows;
ok(rows[0].screen_time_sec === 18000, 'smaller recount (Android forgot history) does not overwrite');
await asRole('anon');
await up(b1.token, DEV_B, [{ day: today, screen_time_sec: 7200, unlocks: 50, night_sec: 300, apps: [] }]);
await up(c1.token, DEV_C, [{ day: today, screen_time_sec: 100, unlocks: 5, apps: [] }]);

console.log('Mentor access');
await asRole('authenticated', '11111111-1111-1111-1111-111111111111');
const g = (await db.query(`select id, name from groups`)).rows;
ok(g.length === 1 && g[0].name === 'Block A', 'mentor sees only own group');
const ov = (await db.query(`select * from mentor_overview($1, current_date, 14)`, [g[0].id])).rows;
ok(ov.length === 2 && ov.map(x => x.full_name).join(',') === 'Asha Kumari,Ravi Singh', 'overview lists the 2 participants of Block A');
ok(ov[0].today_sec === 86400 && ov[0].days_reported === 2 && ov[0].daily.length === 2, 'overview numbers correct');
const otherGroup = (await (async () => { await asOwner(); const x = (await db.query(`select id from groups where name='Block B'`)).rows[0].id; await asRole('authenticated', '11111111-1111-1111-1111-111111111111'); return x; })());
const ov2 = (await db.query(`select * from mentor_overview($1, current_date, 14)`, [otherGroup])).rows;
ok(ov2.length === 0, 'mentor cannot see another group even by asking for its id');
const det = (await db.query(`select * from mentor_participant_days($1, current_date, 30)`, [c1.participant_id])).rows;
ok(det.length === 0, 'mentor cannot read other group participant detail');
const det2 = (await db.query(`select * from mentor_participant_days($1, current_date, 30)`, [a2.participant_id])).rows;
ok(det2.length === 2, 'mentor reads own participant detail');
await expectError(`select * from device_secrets`, [], 'permission denied', 'mentor cannot read tokens');
await expectError(`update participants set full_name='x'`, [], 'permission denied', 'mentor cannot edit data');
await expectError(`insert into daily_usage(participant_id, day, screen_time_sec) values ($1, current_date, 1)`, [a2.participant_id], 'permission denied', 'mentor cannot fake usage');
await db.query(`delete from participants where id=$1`, [c1.participant_id]);
await db.query(`delete from participants where id=$1`, [b1.participant_id]);
await asOwner();
const left = (await db.query(`select count(*)::int n from participants`)).rows[0].n;
ok(left === 2, 'mentor can reset own participant (B removed) but not other group (Meera kept)');
await asRole('anon');
const b2 = await reg('BLOCKA25', 'Ravi Singh', 'CS102', DEV_B);
ok(b2.relinked === false, 'after reset, the phone can register again');

console.log('Not signed in');
await asRole('authenticated', '33333333-3333-3333-3333-333333333333');
ok((await db.query(`select * from participants`)).rows.length === 0, 'random signed-in user (not a mentor) sees nothing');
await asRole('anon');
await expectError(`select * from mentor_overview($1, current_date, 14)`, [g[0].id], 'permission denied', 'anon cannot call mentor functions');


// ===================== v2: timers, websites, SOS, status =====================
const M1 = '11111111-1111-1111-1111-111111111111', M2 = '22222222-2222-2222-2222-222222222222';
const groupA = g[0].id, groupB = otherGroup;
const up2 = (tok, dev, days, status) => db.query(`select public.upload_usage($1,$2,$3::jsonb,'2.0',$4::jsonb) as r`,
  [tok, dev, JSON.stringify(days), status ? JSON.stringify(status) : null]).then(x => x.rows[0].r);

console.log('v2: old app versions keep working');
await asRole('anon');
let r1 = (await db.query(`select public.upload_usage(p_token => $1, p_device_hash => $2, p_days => $3::jsonb, p_app_version => '1.0') as r`,
  [a2.token, DEV_A, JSON.stringify([{ day: today, screen_time_sec: 86400, apps: [] }])])).rows[0].r;
ok(r1.saved === 1 && Array.isArray(r1.limits), 'v0.1 style upload (4 named args) still accepted');

console.log('v2: SOS phone number');
await asRole('authenticated', M1);
let sp = (await db.query(`select public.mentor_set_sos_phone($1, $2) as r`, [groupA, '+91 98765-43210'])).rows[0].r;
ok(sp.sos_phone === '+919876543210', 'mentor sets SOS number (spaces/dashes removed): ' + sp.sos_phone);
await expectError(`select public.mentor_set_sos_phone($1, 'call me')`, [groupA], 'BAD_PHONE', 'nonsense number rejected');
await expectError(`select public.mentor_set_sos_phone($1, '12')`, [groupA], 'BAD_PHONE', 'too-short number rejected');
ok((await db.query(`select public.mentor_set_sos_phone($1, '+91 98765-43210') as r`, [groupA])).rows[0].r.sos_phone === '+919876543210', 'number unchanged after rejected attempts');
await expectError(`select public.mentor_set_sos_phone($1, '+911234567')`, [groupB], 'NOT_ALLOWED', 'mentor cannot set another group\'s number');
await expectError(`update groups set sos_phone = '1'`, [], 'permission denied', 'mentor cannot edit groups directly');

console.log('v2: app timers');
const setLim = (grp, pid, pkg, name, min) => db.query(`select public.mentor_set_limit($1,$2,$3,$4,$5) as id`, [grp, pid, pkg, name, min]).then(x => x.rows[0].id);
const gLim = await setLim(groupA, null, 'com.instagram.android', 'Instagram', 60);
await setLim(groupA, null, 'com.google.android.youtube', 'YouTube', 90);
const pLim = await setLim(groupA, a2.participant_id, 'com.instagram.android', 'Instagram', 30);
const gLim2 = await setLim(groupA, null, 'com.instagram.android', 'Instagram', 45);
ok(gLim2 === gLim, 'changing a group timer updates it instead of duplicating');
await expectError(`select public.mentor_set_limit($1,null,'not a package','X',10)`, [groupA], 'BAD_APP', 'invalid app id rejected');
await expectError(`select public.mentor_set_limit($1,null,'com.x.y','X',0)`, [groupA], 'BAD_MINUTES', '0 minutes rejected');
await expectError(`select public.mentor_set_limit($1,null,'com.x.y','X',2000)`, [groupA], 'BAD_MINUTES', 'more than 24 h rejected');
await expectError(`select public.mentor_set_limit($1,null,'com.x.y','X',10)`, [groupB], 'NOT_ALLOWED', 'cannot set timer for another group');
await expectError(`select public.mentor_set_limit($1,$2,'com.x.y','X',10)`, [groupA, c1.participant_id], 'NOT_ALLOWED', 'cannot set timer on a student from another group');
await expectError(`insert into app_limits(group_id,pkg,minutes) values ($1,'com.a.b',5)`, [groupA], 'permission denied', 'mentor cannot insert timers directly');
ok((await db.query(`select count(*)::int n from app_limits`)).rows[0].n === 3, 'mentor reads own group timers (3)');
await asRole('authenticated', M2);
ok((await db.query(`select count(*)::int n from app_limits`)).rows[0].n === 0, 'other mentor sees none of them');
await expectError(`select public.mentor_remove_limit($1)`, [pLim], 'NOT_ALLOWED', 'other mentor cannot remove a timer');

await asRole('anon');
let ra = await up2(a2.token, DEV_A, [], { usage_access: true, watcher: true, notifications: false });
const lim = Object.fromEntries(ra.limits.map(l => [l.pkg, l.minutes]));
ok(lim['com.instagram.android'] === 30 && lim['com.google.android.youtube'] === 90 && ra.limits.length === 2,
   'phone gets merged timers: personal 30 beats group 45; group YouTube 90');
ok(ra.sos_phone === '+919876543210' && ra.group_name === 'Block A', 'phone gets SOS number and group name');
let rb = await up2(b2.token, DEV_B, [], null);
ok(rb.limits.find(l => l.pkg === 'com.instagram.android').minutes === 45, 'other student gets the group timer (45)');
let rc = await up2(c1.token, DEV_C, [], null);
ok(rc.limits.length === 0 && rc.sos_phone === null, 'student in another group gets no timers / number');
await asRole('authenticated', M1);
await db.query(`select public.mentor_remove_limit($1)`, [pLim]);
await asRole('anon');
ra = await up2(a2.token, DEV_A, [], null);
ok(ra.limits.find(l => l.pkg === 'com.instagram.android').minutes === 45, 'after removing personal timer, group timer applies');

console.log('v2: websites');
const sites = Array.from({ length: 14 }, (_, i) => ({ domain: (i === 0 ? 'YouTube.com' : `site${i}.example`), sec: 1000 - i }));
await up2(a2.token, DEV_A, [{ day: yday, screen_time_sec: 20000, apps: [], sites }], null);
await asOwner();
let row = (await db.query(`select sites from daily_usage where participant_id=$1 and day=$2`, [a2.participant_id, yday])).rows[0];
ok(row.sites.length === 10 && row.sites[0].domain === 'youtube.com', 'sites stored: top 10, lowercased');
await asRole('anon');
await up2(a2.token, DEV_A, [{ day: yday, screen_time_sec: 20001, apps: [] }], null);
await asOwner();
row = (await db.query(`select sites from daily_usage where participant_id=$1 and day=$2`, [a2.participant_id, yday])).rows[0];
ok(row.sites.length === 10, 'an upload without websites keeps the websites already saved');

console.log('v2: status + stop sharing');
await asRole('anon');
await up2(a2.token, DEV_A, [], { usage_access: true, watcher: false, notifications: true });
await db.query(`select public.report_stopped($1,$2)`, [b2.token, DEV_B]);
await expectError(`select public.report_stopped($1,$2)`, [b2.token, DEV_A], 'DEVICE_MISMATCH', 'stop report must come from the same phone');
await asRole('authenticated', M1);
let ovA = Object.fromEntries((await db.query(`select * from mentor_overview($1, current_date, 30)`, [groupA])).rows.map(x => [x.roll_no, x]));
ok(ovA.CS101.watcher_on === false && ovA.CS101.usage_access_on === true && ovA.CS101.notifications_on === true, 'overview shows phone status (timers/websites off)');
ok(ovA.CS102.stopped_at !== null, 'overview shows that a student stopped sharing');
await asRole('anon');
await up2(b2.token, DEV_B, [], null);
await asRole('authenticated', M1);
ovA = Object.fromEntries((await db.query(`select * from mentor_overview($1, current_date, 30)`, [groupA])).rows.map(x => [x.roll_no, x]));
ok(ovA.CS102.stopped_at === null, 'a later upload clears "stopped"');

console.log('v2: SOS');
await asRole('anon');
const sos1 = (await db.query(`select public.send_sos($1,$2,$3,$4,$5,$6) as r`, [a2.token, DEV_A, 12.9716, 77.5946, 25, 30])).rows[0].r;
ok(sos1.sos_id && sos1.sos_phone === '+919876543210', 'SOS sent with location; phone gets the number to call');
const sos2 = (await db.query(`select public.send_sos($1,$2) as r`, [b2.token, DEV_B])).rows[0].r;
ok(!!sos2.sos_id, 'SOS without location is accepted');
await expectError(`select public.send_sos($1,$2)`, ['nope', DEV_A], 'INVALID_TOKEN', 'SOS needs a valid phone token');
await db.query(`select public.update_sos_location($1,$2,$3,$4,$5,$6)`, [b2.token, DEV_B, sos2.sos_id, 28.6139, 77.2090, 15]);
let upd = (await db.query(`select public.update_sos_location($1,$2,$3,1,1,1) as r`, [a2.token, DEV_A, sos2.sos_id])).rows[0].r;
ok(upd.updated === 0, 'a student cannot change another student\'s SOS');
await expectError(`select * from sos_events`, [], 'permission denied', 'phones cannot read SOS table');
let st = (await db.query(`select public.sos_status($1,$2,$3) as r`, [a2.token, DEV_A, sos1.sos_id])).rows[0].r;
ok(st.acknowledged === false, 'phone sees "not seen yet"');
for (let i = 0; i < 4; i++) await db.query(`select public.send_sos($1,$2)`, [a2.token, DEV_A]);
await expectError(`select public.send_sos($1,$2)`, [a2.token, DEV_A], 'SOS_RATE_LIMIT', '6th SOS within 10 minutes is refused (anti-spam)');

await asRole('authenticated', M2);
ok((await db.query(`select * from mentor_sos($1, 30)`, [groupA])).rows.length === 0, 'other mentor sees no SOS from this group');
await expectError(`select public.mentor_ack_sos($1)`, [sos1.sos_id], 'NOT_ALLOWED', 'other mentor cannot acknowledge');
await asRole('authenticated', M1);
const sosList = (await db.query(`select * from mentor_sos($1, 30)`, [groupA])).rows;
ok(sosList.length === 6, 'mentor sees all 6 SOS presses of the group');
const s2row = sosList.find(x => x.id === sos2.sos_id);
ok(Math.abs(s2row.lat - 28.6139) < 1e-6 && s2row.full_name === 'Ravi Singh', 'updated location + name shown to mentor');
await db.query(`select public.mentor_ack_sos($1)`, [sos1.sos_id]);
await asRole('anon');
st = (await db.query(`select public.sos_status($1,$2,$3) as r`, [a2.token, DEV_A, sos1.sos_id])).rows[0].r;
ok(st.acknowledged === true, 'phone sees "your mentor has seen your alert"');

console.log('v2: reset removes everything of that student');
await asRole('authenticated', M1);
await db.query(`delete from participants where id = $1`, [b2.participant_id]);
await asOwner();
ok((await db.query(`select count(*)::int n from sos_events where participant_id=$1`, [b2.participant_id])).rows[0].n === 0, 'SOS history deleted with the student');

console.log('v2.1: group codes cannot be guessed');
await asRole('anon');
const fromIp = (ip) => db.exec(`select set_config('request.headers', '${JSON.stringify({ 'x-forwarded-for': ip + ', 10.0.0.1' })}', false)`);
await fromIp('203.0.113.7');
for (let i = 0; i < 10; i++) {
  const r = (await db.query(`select public.register_device($1,'Guesser','G1',$2) as r`, ['GUESS' + i, H('9')])).rows[0].r;
  if (r.error !== 'INVALID_CODE') ok(false, 'guess should be INVALID_CODE');
}
await expectError(`select public.register_device('BLOCKA25','Guesser','G1',$1)`, [H('9')], 'TOO_MANY_ATTEMPTS', '11th try from the same address is paused, even with the right code');
await fromIp('198.51.100.9');
const okReg = (await db.query(`select public.register_device('BLOCKA25','Other Person','G2',$1) as r`, [H('8')])).rows[0].r;
ok(!!okReg.token, 'a different address is not affected');
await expectError(`select * from register_attempts`, [], 'permission denied', 'phones cannot read the attempt log');
await asRole('authenticated', M1);
await expectError(`select * from register_attempts`, [], 'permission denied', 'mentors cannot read the attempt log');
await asOwner();
ok((await db.query(`select count(*)::int n from register_attempts where ip = '203.0.113.7'`)).rows[0].n === 10, 'failed guesses are recorded (10), first address only');
await db.exec(`select set_config('request.headers', '', false)`);
await asRole('anon');
ok(!!(await db.query(`select public.register_device('BLOCKA25','No Header','G3',$1) as r`, [H('7')])).rows[0].r.token, 'works without address headers (e.g. SQL Editor)');
await asRole('anon');
await expectError(`select public._client_ip()`, [], 'permission denied', 'phones cannot call internal helpers');

// ===================== v3: schedules, blocks, daily limit, time requests =====================
await asRole('anon');
const s1 = await reg('BLOCKA25', 'Asha Kumari', 'CS101', DEV_A);           // same student, fresh token
const s2 = await reg('BLOCKA25', 'Nila Roy', 'CS150', H('d'));
const s3 = await reg('BLOCKB25', 'Meera', 'EE201', DEV_C);
const rules = async (tok, dev) => (await db.query(`select public.phone_rules($1,$2) as r`, [tok, dev])).rows[0].r;

console.log('v3: rules start empty');
let ru = await rules(s2.token, H('d'));
ok(ru.version === 3 && ru.blocked_apps.length === 0 && ru.blocked_sites.length === 0 && ru.schedules.length === 0
   && ru.daily_minutes === null && ru.requests.length === 0, 'a new phone gets empty rules');
ok(s1.rules && Array.isArray(s1.rules.schedules), 'registering returns the rules too');
await expectError(`select public.phone_rules($1,$2)`, [s1.token, DEV_C], 'DEVICE_MISMATCH', 'rules only go to the phone they belong to');
for (const t of ['block_rules', 'schedules', 'daily_limits', 'time_requests'])
  await expectError(`select * from ${t}`, [], 'permission denied', `phones cannot read ${t}`);
await expectError(`select public._rules_for($1)`, [s1.participant_id], 'permission denied', 'phones cannot ask for another student\'s rules');

console.log('v3: blocked apps and websites');
await asRole('authenticated', M1);
const block = (grp, pid, kind, value, label) => db.query(`select public.mentor_set_block($1,$2,$3,$4,$5) as id`, [grp, pid, kind, value, label]).then(x => x.rows[0].id);
const b1id = await block(groupA, null, 'app', 'com.pubg.imobile', 'BGMI');
ok(b1id === await block(groupA, null, 'app', 'com.pubg.imobile', 'BGMI'), 'blocking twice keeps one rule');
await block(groupA, null, 'site', 'https://www.Instagram.com/reels?x=1', '');
const bp = await block(groupA, s1.participant_id, 'site', 'm.example.co.in', '');
await expectError(`select public.mentor_set_block($1,null,'site','not a site','')`, [groupA], 'BAD_SITE', 'nonsense site rejected');
await expectError(`select public.mentor_set_block($1,null,'site','localhost','')`, [groupA], 'BAD_SITE', 'a word without a dot is not a site');
await expectError(`select public.mentor_set_block($1,null,'app','x y','')`, [groupA], 'BAD_APP', 'invalid app id rejected');
await expectError(`select public.mentor_set_block($1,null,'file','a.b','')`, [groupA], 'BAD_REQUEST', 'unknown kind rejected');
await expectError(`select public.mentor_set_block($1,null,'app','com.a.b','')`, [groupB], 'NOT_ALLOWED', 'cannot block for another group');
await expectError(`select public.mentor_set_block($1,$2,'app','com.a.b','')`, [groupA, s3.participant_id], 'NOT_ALLOWED', 'cannot block for a student of another group');
await expectError(`insert into block_rules(group_id,kind,value) values ($1,'app','com.a.b')`, [groupA], 'permission denied', 'mentor cannot write rules directly');

console.log('v3: schedules');
const sched = (id, grp, pid, name, days, a, b, allowed, on = true) => db.query(`select public.mentor_save_schedule($1,$2,$3,$4,$5,$6,$7,$8::jsonb,$9) as id`,
  [id, grp, pid, name, days, a, b, JSON.stringify(allowed), on]).then(x => x.rows[0].id);
const bed = await sched(null, groupA, null, 'Bedtime', [7, 1, 1, 2, 3, 4], 1380, 360, [{ pkg: 'com.spotify.music', name: 'Spotify' }, { pkg: 'bad id' }]);
const study = await sched(null, groupA, s1.participant_id, 'Study', [1, 2, 3, 4, 5], 1080, 1200, []);
await expectError(`select public.mentor_save_schedule(null,$1,null,'X','{8}',1,2,'[]')`, [groupA], 'BAD_DAYS', 'day 8 rejected');
await expectError(`select public.mentor_save_schedule(null,$1,null,'X','{}',1,2,'[]')`, [groupA], 'BAD_DAYS', 'no days rejected');
await expectError(`select public.mentor_save_schedule(null,$1,null,'X','{1}',60,60,'[]')`, [groupA], 'BAD_TIME', 'start = end rejected');
await expectError(`select public.mentor_save_schedule(null,$1,null,'  ','{1}',60,90,'[]')`, [groupA], 'BAD_NAME', 'empty name rejected');
await expectError(`select public.mentor_save_schedule(null,$1,null,'X','{1}',60,90,'[]')`, [groupB], 'NOT_ALLOWED', 'cannot add a schedule to another group');
await expectError(`select public.mentor_save_schedule($2,$1,null,'X','{1}',60,90,'[]')`, [groupB, bed], 'NOT_ALLOWED', 'cannot move a schedule to another group');

console.log('v3: daily limit');
const daily = (grp, pid, m) => db.query(`select public.mentor_set_daily_limit($1,$2,$3)`, [grp, pid, m]);
await daily(groupA, null, 300); await daily(groupA, null, 240); await daily(groupA, s1.participant_id, 180);
await expectError(`select public.mentor_set_daily_limit($1,null,5)`, [groupA], 'BAD_DAILY', 'less than 15 minutes rejected');
await expectError(`select public.mentor_set_daily_limit($1,null,60)`, [groupB], 'NOT_ALLOWED', 'cannot limit another group');

await asRole('anon');
ru = await rules(s1.token, DEV_A);
ok(ru.blocked_apps.length === 1 && ru.blocked_apps[0].pkg === 'com.pubg.imobile' && ru.blocked_apps[0].name === 'BGMI', 'phone gets blocked apps');
ok(JSON.stringify(ru.blocked_sites) === '["example.co.in","instagram.com"]', 'group and personal site blocks add up, cleaned to site names: ' + ru.blocked_sites);
ok(ru.schedules.length === 2 && ru.schedules.find(x => x.name === 'Bedtime').days.join() === '1,2,3,4,7', 'phone gets both schedules, days sorted without repeats');
ok(ru.schedules.find(x => x.name === 'Bedtime').allowed.length === 1, 'invalid allowed app dropped');
ok(ru.daily_minutes === 180, 'personal daily limit (180) beats the group\'s (240)');
ru = await rules(s2.token, H('d'));
ok(ru.daily_minutes === 240 && ru.schedules.length === 1 && ru.blocked_sites.length === 1, 'the other student gets only the group rules');
ru = await rules(s3.token, DEV_C);
ok(ru.daily_minutes === null && ru.schedules.length === 0 && ru.blocked_apps.length === 0, 'another group is not affected');
await asRole('authenticated', M1);
await sched(bed, groupA, null, 'Lights out', [1, 2, 3, 4, 5, 6, 7], 1410, 330, [], false);
await daily(groupA, s1.participant_id, null);
await db.query(`select public.mentor_remove_block($1)`, [bp]);
await asRole('anon');
ru = await rules(s1.token, DEV_A);
ok(ru.schedules.length === 1 && ru.schedules[0].id === study, 'a paused schedule is not sent to phones');
ok(ru.daily_minutes === 240 && ru.blocked_sites.length === 1, 'removing personal rules falls back to the group\'s');

console.log('v3: asking for more time');
const ask = (tok, dev, kind, target, min, reason = '', day = today) => db.query(`select public.request_time($1,$2,$3,$4,'Instagram',$5,$6,$7::date) as r`,
  [tok, dev, kind, target, min, reason, day]).then(x => x.rows[0].r);
const q1 = await ask(s1.token, DEV_A, 'app', 'com.instagram.android', 15, 'x'.repeat(300));
const q1b = await ask(s1.token, DEV_A, 'app', 'com.instagram.android', 30);
ok(q1.id === q1b.id && q1.rules.requests.length === 1 && q1.rules.requests[0].status === 'pending', 'asking again while one is open does not create a second');
const q2 = await ask(s2.token, H('d'), 'daily', 'ignored', 30, 'Online exam');
await expectError(`select public.request_time($1,$2,'app','','X',15,'',$3::date)`, [s1.token, DEV_A, today], 'BAD_REQUEST', 'an app request needs an app');
await expectError(`select public.request_time($1,$2,'app','com.a.b','X',1000,'',$3::date)`, [s1.token, DEV_A, today], 'BAD_MINUTES', '1000 minutes rejected');
await expectError(`select public.request_time($1,$2,'app','com.a.b','X',15,'','2020-01-01')`, [s1.token, DEV_A], 'BAD_REQUEST', 'old day rejected');
await expectError(`select public.request_time('nope',$1,'daily','','',15,'',$2::date)`, [DEV_A, today], 'INVALID_TOKEN', 'needs a valid phone token');
await expectError(`select public.mentor_decide_request($1,true,60)`, [q1.id], 'permission denied', 'a student cannot approve their own request');
await asRole('authenticated', M2);
ok((await db.query(`select * from mentor_requests($1)`, [groupA])).rows.length === 0, 'other mentor sees no requests from this group');
await expectError(`select public.mentor_decide_request($1,true,15)`, [q1.id], 'NOT_ALLOWED', 'other mentor cannot decide');
await expectError(`select public.mentor_remove_schedule($1)`, [study], 'NOT_ALLOWED', 'other mentor cannot remove a schedule');
await expectError(`select public.mentor_remove_block($1)`, [b1id], 'NOT_ALLOWED', 'other mentor cannot remove a block');
ok((await db.query(`select (select count(*) from block_rules)::int + (select count(*) from schedules)::int + (select count(*) from daily_limits)::int as n`)).rows[0].n === 0, 'other mentor sees none of the rules');
await asRole('authenticated', M1);
let reqs = (await db.query(`select * from mentor_requests($1)`, [groupA])).rows;
ok(reqs.length === 2 && reqs.every(x => x.status === 'pending') && reqs.find(x => x.id === q1.id).reason.length === 140, 'mentor sees both requests; long reason shortened');
await db.query(`select public.mentor_decide_request($1,true,20)`, [q1.id]);
await db.query(`select public.mentor_decide_request($1,false)`, [q2.id]);
await expectError(`select public.mentor_decide_request($1,true,60)`, [q1.id], 'ALREADY_DECIDED', 'a request can only be decided once');
await asRole('anon');
ru = await rules(s1.token, DEV_A);
ok(ru.requests[0].status === 'approved' && ru.requests[0].granted === 20 && ru.requests[0].day === today, 'phone sees 20 approved minutes for today');
ru = await rules(s2.token, H('d'));
ok(ru.requests[0].status === 'declined' && ru.requests[0].granted === null, 'the other phone sees that it was declined');
for (let i = 0; i < 11; i++) await ask(s2.token, H('d'), 'app', 'com.app.n' + i, 15);
await expectError(`select public.request_time($1,$2,'app','com.app.more','X',15,'',$3::date)`, [s2.token, H('d'), today], 'REQUEST_LIMIT', 'at most 12 requests a day');

console.log('v3: which phones can enforce the new rules');
await up2(s1.token, DEV_A, [], { usage_access: true, watcher: true, notifications: true, features: 3 });
await up2(s2.token, H('d'), [], { usage_access: true, watcher: true, notifications: true });
await asRole('authenticated', M1);
ovA = Object.fromEntries((await db.query(`select * from mentor_overview($1, current_date, 30)`, [groupA])).rows.map(x => [x.roll_no, x]));
ok(ovA.CS101.features === 3 && ovA.CS150.features === 0, 'overview shows who has the new controls active');
await db.query(`delete from participants where id = $1`, [s1.participant_id]);
await asOwner();
ok((await db.query(`select (select count(*) from time_requests where participant_id=$1)::int + (select count(*) from schedules where participant_id=$1)::int as n`, [s1.participant_id])).rows[0].n === 0, 'reset removes the student\'s rules and requests');

// ===================== v4: uninstall password =====================
console.log('v4: uninstall password');
await asRole('anon');
const DEV_E = H('e');
const e1 = await reg('BLOCKA25', 'Ira Sen', 'CS160', DEV_E);
const setLock = (tok, dev, pw) => db.query(`select public.set_uninstall_lock($1,$2,$3) as r`, [tok, dev, pw]).then(x => x.rows[0].r);
const lockEvents = (tok, dev, ev) => db.query(`select public.report_lock_events($1,$2,$3::jsonb) as r`, [tok, dev, JSON.stringify(ev)]).then(x => x.rows[0].r);
ok((await rules(e1.token, DEV_E)).release_lock === false, 'nothing to release before a password is set');
await setLock(e1.token, DEV_E, 'river-mango-482');
await expectError(`select public.set_uninstall_lock($1,$2,'short')`, [e1.token, DEV_E], 'BAD_PASSWORD', 'a password under 6 characters is refused');
await expectError(`select public.set_uninstall_lock($1,$2,null)`, [e1.token, DEV_E], 'BAD_PASSWORD', 'an empty password is refused');
await expectError(`select public.set_uninstall_lock($1,$2,'river-mango-482')`, [e1.token, DEV_A], 'DEVICE_MISMATCH', 'only from the phone it belongs to');
await expectError(`select * from uninstall_locks`, [], 'permission denied', 'phones cannot read the passwords');
await expectError(`select public.mentor_lock_password($1)`, [e1.participant_id], 'permission denied', 'phones cannot call the mentor function');
ok((await lockEvents(e1.token, DEV_E, [{ kind: 'wrong', ago_sec: 120 }, { kind: 'wrong', ago_sec: 60 }, { kind: 'help' }, { kind: 'typed', text: 'secret' }])).saved === 3, 'wrong tries and a request for help are saved, anything else is dropped');
await expectError(`select public.report_lock_events($1,$2,'{}'::jsonb)`, [e1.token, DEV_E], 'BAD_PAYLOAD', 'events must be a list');

await asRole('authenticated', M1);
let lk = (await db.query(`select * from mentor_locks($1)`, [groupA])).rows;
ok(lk.length === 1 && lk[0].participant_id === e1.participant_id && lk[0].set_at && !lk[0].released_at, 'mentor sees who has a password set');
ok(lk[0].events.length === 3 && lk[0].events[0].kind === 'help' && lk[0].events.filter(x => x.kind === 'wrong').length === 2, 'mentor sees each wrong try and the request for help, newest first');
ok(!JSON.stringify(lk).includes('river') && !JSON.stringify(lk).includes('secret'), 'the list holds no password and nothing that was typed');
ok((await db.query(`select public.mentor_lock_password($1) as p`, [e1.participant_id])).rows[0].p === 'river-mango-482', 'mentor can look up the password to help');
await expectError(`select * from uninstall_locks`, [], 'permission denied', 'mentors cannot read the table directly');
await expectError(`select * from lock_events`, [], 'permission denied', 'nor the events');
await asRole('authenticated', M2);
ok((await db.query(`select * from mentor_locks($1)`, [groupA])).rows.length === 0, 'other mentor sees nothing');
await expectError(`select public.mentor_lock_password($1)`, [e1.participant_id], 'NOT_ALLOWED', 'other mentor cannot see the password');
await expectError(`select public.mentor_release_lock($1)`, [e1.participant_id], 'NOT_ALLOWED', 'other mentor cannot turn it off');

await asRole('anon');
await up2(e1.token, DEV_E, [], { usage_access: true, watcher: true, lock: true });
ok((await rules(e1.token, DEV_E)).release_lock === false, 'a normal report keeps the password on');
await asRole('authenticated', M1);
await db.query(`select public.mentor_release_lock($1)`, [e1.participant_id]);
await asRole('anon');
ok((await rules(e1.token, DEV_E)).release_lock === true, 'after the mentor turns it off, the phone is told');
await up2(e1.token, DEV_E, [], { usage_access: true, watcher: true });
ok((await rules(e1.token, DEV_E)).release_lock === true, 'an older app that does not report it changes nothing');
await up2(e1.token, DEV_E, [], { usage_access: true, watcher: true, lock: false });
ok((await rules(e1.token, DEV_E)).release_lock === false, 'once the phone reports it is off, the password is deleted');
await asRole('authenticated', M1);
ok((await db.query(`select public.mentor_lock_password($1) as p`, [e1.participant_id])).rows[0].p === null, 'and the mentor can no longer see it');
await asRole('anon');
await setLock(e1.token, DEV_E, 'new-one-77');
for (let i = 0; i < 3; i++) await lockEvents(e1.token, DEV_E, Array.from({ length: 20 }, () => ({ kind: 'wrong' })));
await asOwner();
ok((await db.query(`select count(*)::int n from lock_events where participant_id=$1`, [e1.participant_id])).rows[0].n === 40, 'at most 40 events a day are kept');
await db.query(`delete from participants where id=$1`, [e1.participant_id]);
ok((await db.query(`select (select count(*) from uninstall_locks)::int + (select count(*) from lock_events)::int as n`)).rows[0].n === 0, 'reset deletes the password and the events');

// ===================== Upgrade from v1 =====================
console.log('Upgrade: v1 database -> v2 keeps data');
const v1Path = new URL('./fixtures/schema_v1.sql', import.meta.url);
if (fs.existsSync(v1Path)) {
  const db2 = new PGlite();
  await db2.exec(`create role anon nologin; create role authenticated nologin;
    grant usage on schema public to anon, authenticated;
    alter default privileges in schema public grant all on tables to anon, authenticated;
    alter default privileges in schema public grant execute on functions to anon, authenticated;
    create schema auth; grant usage on schema auth to anon, authenticated;
    create table auth.users (id uuid primary key, email text);
    create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.sub', true), '')::uuid $$;
    grant execute on function auth.uid() to anon, authenticated;
    insert into auth.users values ('${M1}', 'mentor@college.edu');`);
  await db2.exec(fs.readFileSync(v1Path, 'utf8'));
  await db2.query(`select public.setup_group('Old', 'OLD1', 'mentor@college.edu')`);
  const old = (await db2.query(`select public.register_device('OLD1','Old Student','R9',$1) as r`, [DEV_A])).rows[0].r;
  await db2.query(`select public.upload_usage($1,$2,$3::jsonb,'1.0')`, [old.token, DEV_A, JSON.stringify([{ day: today, screen_time_sec: 4321, apps: [{ pkg: 'a.b', name: 'AB', sec: 4000, opens: 3 }] }])]);
  await db2.exec(schema);
  await db2.exec(schema);
  const kept = (await db2.query(`select screen_time_sec, sites from daily_usage`)).rows;
  ok(kept.length === 1 && kept[0].screen_time_sec === 4321 && Array.isArray(kept[0].sites), 'existing reports kept; new websites column added');
  const after = (await db2.query(`select public.upload_usage(p_token => $1, p_device_hash => $2, p_days => '[]'::jsonb, p_app_version => '1.0') as r`, [old.token, DEV_A])).rows[0].r;
  ok(after.saved === 0 && after.group_name === 'Old', 'already-installed v0.1 phones keep working after the upgrade (same token)');
  ok(after.rules && after.rules.version === 3, 'the upgraded database answers with the new rules');
  const fns = (await db2.query(`select count(*)::int n from pg_proc where proname = 'upload_usage'`)).rows[0].n;
  ok(fns === 1, 'only one upload_usage function exists (old one replaced)');
} else {
  console.log('  (skipped: fixtures/schema_v1.sql not found)');
}

console.log(`\n${pass} passed, ${fail} failed`);
process.exit(fail ? 1 : 0);

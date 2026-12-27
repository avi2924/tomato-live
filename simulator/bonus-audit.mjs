import {execFileSync} from 'node:child_process';
import {isIPv4} from 'node:net';
import {readFileSync,writeFileSync} from 'node:fs';
import assert from 'node:assert/strict';

const run=process.argv[2];
assert.match(run??'',/^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$/);
const {TOMATO_EC2_IP:ip,TOMATO_SSH_KEY:key}=process.env;
assert(isIPv4(ip)&&key,'Set TOMATO_EC2_IP and TOMATO_SSH_KEY');
const sql=readFileSync(new URL('audit.sql',import.meta.url),'utf8');
const details=`
SELECT json_agg(json_build_object(
  'slot', split_part(o.idempotency_key, ':', 2),
  'surge', f.surge,
  'partner', split_part(p.idempotency_key, ':', 2)
) ORDER BY o.idempotency_key)
FROM orders o JOIN rider_offers f ON o.id=f.order_id
LEFT JOIN orders p ON p.id=f.paired_order_id AND p.idempotency_key LIKE (:'run' || ':%')
WHERE o.idempotency_key LIKE (:'run' || ':%') AND f.accepted_at IS NOT NULL;`;
// JSON aggregate output can contain line breaks. Separate the two queries with a marker.
const output=execFileSync('ssh',['-T','-o','BatchMode=yes','-o','StrictHostKeyChecking=yes',
  '-o','ConnectTimeout=10','-i',key,'ubuntu@'+ip,
  'cd /opt/tomato-live && docker compose exec -T db psql -XAtq -v ON_ERROR_STOP=1 -v run='+run+' -U tomato -d tomato'],
  {encoding:'utf8',timeout:30000,input:"BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;\n"+sql+"\nSELECT 'CHECK_FLAGS';\n"+details+"\nCOMMIT;\n"});
const [audit,flags]=output.split('CHECK_FLAGS').map(value=>JSON.parse(value));
console.log({audit,flags});
for(const [name,value] of Object.entries({orders:4,verified:4,duplicate_orders:0,over_capacity:0,
  peak_active:2,assigned_riders:3,accepted_pairs:1,surge_assignments:2,live_offers:0,outbox:0}))
  assert.equal(audit[name],value,name);
assert.deepEqual(flags,[
  {slot:'0-0',surge:false,partner:null},{slot:'0-1',surge:false,partner:null},
  {slot:'1-0',surge:true,partner:null},{slot:'1-1',surge:true,partner:'1-0'}
]);
writeFileSync(new URL('bonus-results/bonus-audit-'+run+'.json',import.meta.url),
  JSON.stringify({run,audit,flags},null,2)+'\n');
console.log('PASS database audit');

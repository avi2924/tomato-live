import {readFileSync,readdirSync} from 'node:fs';
const dir=new URL('results/',import.meta.url);
const reports=readdirSync(dir).filter(name=>name.endsWith('.json'))
  .map(name=>JSON.parse(readFileSync(new URL(name,dir),'utf8')))
  .sort((a,b)=>a.started.localeCompare(b.started));
console.table(reports.map(r=>({
  run:r.run.slice(0,8),profile:r.profile,delivered:r.delivered+'/'+r.requested,
  seconds:r.elapsedMs/1000,p50ms:r.latencyMs.readyToAssignment?.p50,
  p95ms:r.latencyMs.readyToAssignment?.p95,p99ms:r.latencyMs.readyToAssignment?.p99,
  duplicates:r.audit?.duplicate_orders,overload:r.audit?.over_capacity,
  errors:r.errors,pass:r.pass
})));

import {createHmac, randomUUID} from 'node:crypto';
import {setTimeout as sleep} from 'node:timers/promises';
import {execFileSync} from 'node:child_process';
import {readFileSync, writeFileSync, mkdirSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import assert from 'node:assert/strict';

const profiles = {rush:[8,4,8],smoke:[10,10,5],standard:[200,100,20],evaluation:[300,100,10]};
const profile = process.argv[2] ?? 'standard';
assert(Object.hasOwn(profiles,profile),'Choose rush, smoke, standard or evaluation');
const [count,n,batch] = profiles[profile];
const key=process.env.WEBHOOK_SECRET;
assert(key,'Run node --env-file=.env simulator/run.mjs from the repository root');
const run=randomUUID(), started=new Date().toISOString(), now=()=>performance.now();
const metrics={},errors=[],orders=new Map(),accepted=new Set(),done=new Set(),seen=new Set();
let stop=false,duplicates=0,ready=0,pings=0,latestCreate=0;
const attempts=new Set();
const record=(label,value)=>(metrics[label]??=[]).push(value);
function stats(values) {
  values.sort((a,b)=>a-b);
  const p=q=>Math.round(values[Math.ceil(q*values.length)-1]);
  return {samples:values.length,p50:p(.5),p95:p(.95),p99:p(.99),max:p(1)};
}
async function api(label,path,user,body,headers={}) {
  const start=now();
  if(user) headers.Authorization='Bearer '+user.token;
  headers['Content-Type']='application/json';
  const r=await fetch('http://127.0.0.1:8080/api'+path,{
    method:body===undefined?'GET':'POST',headers,signal:AbortSignal.timeout(15000),
    body:typeof body==='string'?body:JSON.stringify(body)
  });
  const data=await r.json();
  if(!r.ok) throw Error(label+' HTTP '+r.status);
  record(label,now()-start);
  return data;
}
function track(promise) {
  const task=promise.catch(e=>errors.push(e.message)).finally(()=>attempts.delete(task));
  attempts.add(task);
}
const near={lat:15+Math.random()*30,lng:75};
const {riders,customers,restaurants}=await api('seed','/eval/actors',null,{
  riders:n,customers:count,restaurants:profile==="rush"?1:10,near,rider_capacity:2
});
assert.equal(riders.length,n);
const path=r=>'/riders/'+r.id;
async function ping(r,i,tick) {
  const angle=2*Math.PI*i/n+tick*.07, radius=.002+(i%10)*.0004;
  await api('ping',path(r)+'/location',r,{lat:near.lat+radius*Math.cos(angle),lng:near.lng+radius*Math.sin(angle)});
  pings++;
}
const change=(id,actor,status)=>api(status,'/orders/'+id+'/status',actor,{status});
async function create(i) {
  const shop=restaurants[i%restaurants.length], customer=customers[i];
  const {id,total}=await api('create','/orders',customer,{
    restaurant_id:shop.id,total:150+i,delivery:{lat:near.lat+.004,lng:near.lng+.003}
  },{'Idempotency-Key':run+':'+i});
  latestCreate=Math.max(latestCreate,now()-start);
  const item={customer};
  orders.set(id,item);
  const raw=JSON.stringify({id:randomUUID(),type:'payment.succeeded',data:{order_id:id,amount:total}});
  const t=Math.floor(Date.now()/1000);
  const mac=createHmac('sha256',key).update(t+'.'+raw).digest('hex');
  await api('payment','/payments/webhook',null,raw,{'X-Signature':'t='+t+',v1='+mac});
  await change(id,shop,'ACCEPTED');
  item.sent=now();
  await change(id,shop,'READY');
  ready++;
}
async function deliver(r,offer,item) {
  const id=offer.order_id;
  record('readyToOffer',now()-item.sent);
  const assignment=await api('accept',path(r)+'/offers/'+offer.offer_id+'/accept',r,{});
  assert(assignment.rider_id===r.id && assignment.order_id===id,'wrong assignment');
  if(accepted.has(id)) duplicates++;
  accepted.add(id);
  record('readyToAssignment',now()-item.sent);
  await sleep(profile==="rush"?4000:1000);
  await change(id,r,'PICKED_UP');
  await sleep(5000);
  await change(id,r,'DELIVERED');
  const result=await api('verify','/orders/'+id,item.customer);
  assert(result.status==='DELIVERED' && result.rider_id===r.id && result.payment_status==='PAID','invalid final order');
  done.add(id);
}
async function loop(interval,offset,action) {
  let next=now()+offset;
  while(!stop) {
    await sleep(Math.max(0,next-now()));
    if(stop) break;
    try { await action(); } catch(e) { errors.push(e.message); }
    next=Math.max(next+interval,now()+10);
  }
}
async function poll(r) {
  const {offers}=await api('poll',path(r)+'/offers',r);
  for(const f of offers) {
    if(!orders.has(f.order_id)||seen.has(f.offer_id)) continue;
    seen.add(f.offer_id);
    track(deliver(r,f,orders.get(f.order_id)));
  }
}
console.log('Run',run,profile);
const loops=[];
for(let i=0;i<n;i+=10) await Promise.all(riders.slice(i,i+10).map((r,j)=>ping(r,i+j,0)));
const start=now();
riders.forEach((r,i)=>{
  let tick=0;
  loops.push(loop(5000,1000+4000*i/n,()=>ping(r,i,++tick)),loop(1500,1500*i/n,()=>poll(r)));
});
const progress=setInterval(()=>console.log({created:orders.size,ready,assigned:accepted.size,delivered:done.size,errors:errors.length}),10000);
for(let i=0;i<count;i+=batch) {
  await sleep(Math.max(0,start+3000*i/batch-now()));
  for(let j=i;j<Math.min(count,i+batch);j++) track(create(j));
}
while(done.size<count && now()-start<150000 && errors.length<30) await sleep(100);
stop=true;
clearInterval(progress);
const elapsed=Math.round(now()-start);
await Promise.all(loops);
await Promise.all([...attempts]);
let audit;
try {
  const sql=readFileSync(new URL('audit.sql',import.meta.url),'utf8');
  audit=JSON.parse(execFileSync('docker',['compose','exec','-T','postgres','psql','-XAtq','-v','ON_ERROR_STOP=1','-v','run='+run,'-U','tomato','-d',process.env.SIMULATOR_DB ?? 'tomato'],{
    input:sql,encoding:'utf8',cwd:fileURLToPath(new URL('../',import.meta.url)),timeout:30000
  }));
} catch { errors.push('Database audit failed'); }
const bonusOk=profile!=="rush" || (audit?.accepted_pairs>0 && audit?.surge_assignments>0);
const pass=bonusOk && !errors.length && !duplicates && done.size===count && ready===count && accepted.size===count
  && audit?.orders===count && audit.verified===count && !audit.duplicate_orders && !audit.over_capacity
  && !audit.live_offers && !audit.outbox && latestCreate<=120000 && elapsed<=120000;
const report={profile,run,started,node:process.version,riders:n,capacity:2,requested:count,created:orders.size,ready,
  assigned:accepted.size,delivered:done.size,duplicates,pings,lastCreateMs:Math.round(latestCreate),elapsedMs:elapsed,
  errors:errors.length,firstErrors:errors.slice(0,5),audit,latencyMs:Object.fromEntries(
    Object.entries(metrics).map(([k,v])=>[k,stats(v)])),pass};
const dir=new URL('results/',import.meta.url);
mkdirSync(dir,{recursive:true});
const file=new URL(profile+'-'+run+'.json',dir);
writeFileSync(file,JSON.stringify(report,null,2)+'\n');
console.log(report,fileURLToPath(file));
if(!pass) process.exitCode=1;

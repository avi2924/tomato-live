import {createHmac,randomUUID} from 'node:crypto';
import assert from 'node:assert/strict';
import {setTimeout as wait} from 'node:timers/promises';

const secret = process.env.WEBHOOK_SECRET;
assert(secret,'Load the root .env with --env-file=../.env');
async function api(path, actor, body, extra={}, expected=[200]) {
  const headers = {'Content-Type':'application/json',...extra};
  if (actor) headers.Authorization='Bearer '+actor.token;
  const res = await fetch('http://127.0.0.1:8080/api'+path,{
    method:body===undefined?'GET':'POST', headers,
    body:typeof body==='string'?body:JSON.stringify(body)
  });
  const result = await res.json();
  assert(expected.includes(res.status),path+' '+res.status+' '+(result.error?.message ?? ''));
  return result;
}
const near={lat:20+Math.random()*15,lng:75};
const actors=await api('/eval/actors',null,{riders:1,restaurants:1,customers:2,near,rider_capacity:1});
const [customer,stranger]=actors.customers, [shop]=actors.restaurants, [rider]=actors.riders;
const create=()=>api('/orders',customer,{restaurant_id:shop.id,total:125,delivery:{...near,lng:75.03}},
  {'Idempotency-Key':randomUUID()},[201]);
const {id,total}=await create();
const status=(order,actor,state)=>api('/orders/'+order+'/status',actor,{status:state});
const ping=lng=>api('/riders/'+rider.id+'/location',rider,{...near,lng});

async function open(order,actor,code=200) {
  const headers={Accept:'text/event-stream'};
  if(actor) headers.Authorization='Bearer '+actor.token;
  const res=await fetch('http://127.0.0.1:8080/api/orders/'+order+'/track',{
    headers,signal:AbortSignal.timeout(150000)
  });
  assert.equal(res.status,code);
  if(code!==200) { await res.body.cancel(); return; }
  assert.match(res.headers.get('content-type'),/text\/event-stream/);
  const reader=res.body.pipeThrough(new TextDecoderStream()).getReader();
  let buffer='';
  async function next() {
    while(true) {
      const parts=buffer.split(/\r?\n\r?\n/);
      if(parts.length>1) {
        const frame=parts.shift();
        buffer=parts.join('\n\n');
        if(frame.startsWith(':')) continue;
        const data=frame.split(/\r?\n/).find(s=>s.startsWith('data:'));
        const snapshot=JSON.parse(data.slice(5));
        assert.equal(snapshot.order_id,order);
        return snapshot;
      }
      const {value,done}=await reader.read();
      if(done) return null;
      buffer+=value;
    }
  }
  return {next,close:()=>reader.cancel()};
}
await open(id,null,401);
await open(id,stranger,403);
await open(id,rider,403);
const stream=await open(id,customer);
assert.equal((await stream.next()).status,'PLACED');
console.log('PASS access checks and initial snapshot');
const raw=JSON.stringify({id:randomUUID(),type:'payment.succeeded',data:{order_id:id,amount:total}});
const t=Math.floor(Date.now()/1000);
const mac=createHmac('sha256',secret).update(t+'.'+raw).digest('hex');
await api('/payments/webhook',null,raw,{'X-Signature':'t='+t+',v1='+mac});
await status(id,shop,'ACCEPTED');
assert.equal((await stream.next()).status,'ACCEPTED');
await ping(74.995);
await status(id,shop,'READY');
const ready=await stream.next();
assert.equal(ready.status,'READY');
assert.equal(ready.eta_seconds,null);
const offers='/riders/'+rider.id+'/offers';
let offer;
for(let i=0;i<60&&!offer;i++) {
  offer=(await api(offers,rider)).offers.find(x=>x.order_id===id);
  if(!offer) await wait(250);
}
assert(offer,'No offer from RabbitMQ worker');
await api(offers+'/'+offer.offer_id+'/accept',rider,{});
const assigned=await stream.next();
assert.equal(assigned.rider_id,rider.id);
assert(assigned.eta_seconds>0);
await status(id,rider,'PICKED_UP');
const picked=await stream.next();
assert.equal(picked.status,'PICKED_UP');
await ping(75.02);
const moved=await stream.next();
assert.equal(moved.lng,75.02);
assert(moved.eta_seconds>0 && moved.eta_seconds<picked.eta_seconds);
console.log('PASS dispatch, pickup and ETA change',picked.eta_seconds,'->',moved.eta_seconds,'seconds');
await stream.close();
const resumed=await open(id,customer);
assert.deepEqual(await resumed.next(),moved);
console.log('PASS reconnect');
if(!process.argv.includes('--quick')) {
  console.log('Waiting for rider to go offline after 60 seconds...');
  const offline=await resumed.next();
  assert.equal(offline.online,false);
  assert.equal(offline.lat,null);
  assert.equal(offline.eta_seconds,null);
  await ping(75.029);
  assert.equal((await resumed.next()).online,true);
  console.log('PASS offline and online recovery');
}
await status(id,rider,'DELIVERED');
const end=await resumed.next();
assert.equal(end.status,'DELIVERED');
assert.equal(end.eta_seconds,0);
assert.equal(end.lat,null);
assert.equal(await resumed.next(),null);
const cancelled=await create();
await status(cancelled.id,customer,'CANCELLED');
const closed=await open(cancelled.id,customer);
assert.equal((await closed.next()).status,'CANCELLED');
assert.equal(await closed.next(),null);
console.log('PASS delivery, cancellation and stream closure');

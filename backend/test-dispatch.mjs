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
const near={lat:20+Math.random()*20,lng:75};
const group=await api('/eval/actors',null,{riders:2,restaurants:1,customers:1,near,rider_capacity:1});
const [a,b]=group.riders, [customer]=group.customers, [shop]=group.restaurants;
const path=r=>'/riders/'+r.id;
async function ping() {
  await api(path(a)+'/location',a,near);
  await api(path(b)+'/location',b,{...near,lat:near.lat+0.01});
}
const status=(id,actor,status)=>api('/orders/'+id+'/status',actor,{status});
async function ready() {
  const {id,total}=await api('/orders',customer,{restaurant_id:shop.id,total:123,delivery:near},
    {'Idempotency-Key':randomUUID()},[201]);
  const raw=JSON.stringify({id:randomUUID(),type:'payment.succeeded',data:{order_id:id,amount:total}});
  const t=Math.floor(Date.now()/1000);
  const mac=createHmac('sha256',secret).update(t+'.'+raw).digest('hex');
  await api('/payments/webhook',null,raw,{'X-Signature':'t='+t+',v1='+mac});
  await status(id,shop,'ACCEPTED');
  await status(id,shop,'READY');
  return id;
}
async function find(r,id) {
  for(let i=0;i<40;i++) {
    const {offers}=await api(path(r)+'/offers',r);
    const offer=offers.find(x=>x.order_id===id);
    if(offer) return path(r)+'/offers/'+offer.offer_id+'/accept';
    await wait(250);
  }
  throw Error('No expected offer for '+id+' within 10 seconds. Check the dispatch logs.');
}
async function deliver(id,r) {
  assert.equal((await api('/orders/'+id,customer)).rider_id,r.id);
  await status(id,r,'PICKED_UP');
  assert.equal((await status(id,r,'DELIVERED')).status,'DELIVERED');
}
await ping();
const first=await ready();
const accept=await find(a,first);
await api(accept,b,{}, {},[403]);
const attempts=await Promise.all(Array.from({length:8},()=>api(accept,a,{}, {},[200,409])));
assert.equal(attempts.filter(x=>x.order_id===first).length,1);
console.log('PASS nearest rider, ownership and one winner from 8 accepts');
const second=await ready();
await api(await find(b,second),b,{});
console.log('PASS full rider skipped');
await deliver(first,a);
await deliver(second,b);
await ping();
const third=await ready();
const late=await find(a,third);
console.log('PASS capacity released after delivery');
if (process.argv.includes('--quick')) {
  await api(late,a,{});
  await deliver(third,a);
} else {
  console.log('Waiting for the 30-second offer deadline...');
  for(let i=0;i<8;i++) { await wait(4000); await ping(); }
  await api(late,a,{}, {},[409]);
  await api(await find(b,third),b,{});
  await deliver(third,b);
  console.log('PASS late acceptance rejected, next rider assigned and delivered');
}

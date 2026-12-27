import {createHmac,randomUUID} from 'node:crypto';
import assert from 'node:assert/strict';
import {setTimeout as sleep} from 'node:timers/promises';
import {writeFileSync,mkdirSync} from 'node:fs';

const origin='https://tomato-live-api.duckdns.org';
const run=randomUUID();
const report={run,origin,started:new Date().toISOString()};
const mode=process.argv[2];
assert(['limits','dispatch'].includes(mode),'Choose limits or dispatch');
async function api(path,actor,body,headers={},status=200) {
  if(actor) headers.Authorization='Bearer '+actor.token;
  headers['Content-Type']='application/json';
  const res=await fetch(origin+'/api'+path,{method:body===undefined?'GET':'POST',
    redirect:'error',signal:AbortSignal.timeout(20000),headers,
    body:typeof body==='string'?body:JSON.stringify(body)});
  assert.equal(res.status,status,path+' returned '+res.status+' expected '+status);
  const data=await res.json();
  if(status===429){
    assert.equal(data.error.code,429);
    const wait=Number(res.headers.get('Retry-After'));
    assert(Number.isInteger(wait)&&wait>0&&wait<=60);
    return wait;
  }
  return data;
}
function seed(lat,riders,restaurants) {
  return api('/eval/actors',null,{near:{lat,lng:75},customers:2,riders,restaurants,rider_capacity:2});
}
async function limits(){
  const {customers:[a,b]}=await seed(20,0,0);
  // Invalid payloads pass through the limiter and stop at validation before Groq.
  const ask=(actor,status)=>api('/support/ask',actor,{}, {},status);
  for(let i=0;i<15;i++) await ask(a,400);
  const wait=await ask(a,429);
  await ask(b,400);
  console.log('PASS 15 validation responses, 16th throttled, second actor unaffected. Retry-After',wait);
  await sleep((wait+1)*1000);
  await ask(a,400);
  report.limits={validated:15,blockedAt:16,status:429,retryAfterSeconds:wait,isolated:true,recovered:true};
}
async function main(){
  console.log(mode,run);
  assert.equal((await api('/health')).status,'UP');
  if(mode==='limits') await limits();
  else await dispatch();
  const dir=new URL('bonus-results/',import.meta.url);
  mkdirSync(dir,{recursive:true});
  writeFileSync(new URL('bonus-'+mode+'-'+run+'.json',dir),JSON.stringify(report,null,2)+'\n');
  console.log('PASS',report);
}
await main();

async function dispatch(){
  const key=process.env.WEBHOOK_SECRET;
  assert(key,'Set WEBHOOK_SECRET');
  const base=16+Math.random()*10;
  for(const surge of [false,true]){
    const lat=base+Number(surge);
    const {customers,riders:[busy,idle],restaurants:[shop]}=await seed(lat,2,1);
    const gap=250, distance=surge?1200:300;
    const ping=(actor,m)=>api('/riders/'+actor.id+'/location',actor,{lat:lat+m/111195,lng:75});
    const change=(id,user,status)=>api('/orders/'+id+'/status',user,{status});
    const orders=[];
    for(const [i,user] of customers.entries()){
      const {id,total}=await api('/orders',user,{restaurant_id:shop.id,total:125,
        delivery:{lat:lat+.01+.001*i,lng:75}},
        {'Idempotency-Key':run+':'+Number(surge)+'-'+i},201);
      const raw=JSON.stringify({id:randomUUID(),type:'payment.succeeded',data:{order_id:id,amount:total}});
      const t=Math.floor(Date.now()/1000);
      const mac=createHmac('sha256',key).update(t+'.'+raw).digest('hex');
      await api('/payments/webhook',null,raw,{'X-Signature':'t='+t+',v1='+mac});
      await change(id,shop,'ACCEPTED');
      orders.push(id);
    }
    async function assign(id,rider){
      await change(id,shop,'READY');
      const path='/riders/'+rider.id+'/offers';
      const until=Date.now()+18000;
      while(Date.now()<until){
        const offer=(await api(path,rider)).offers.find(f=>f.order_id===id);
        if(offer){
          const result=await api(path+'/'+offer.offer_id+'/accept',rider,{});
          assert.equal(result.rider_id,rider.id);
          assert.equal(result.order_id,id);
          return;
        }
        await sleep(400);
      }
      throw Error('Expected rider did not receive offer for '+id);
    }
    // Only the first rider is online for order one. Keep it READY until both acceptances.
    await ping(busy,distance+gap);
    await assign(orders[0],busy);
    await Promise.all([ping(busy,distance+gap),ping(idle,distance)]);
    const assigned=[busy,surge?busy:idle];
    await assign(orders[1],assigned[1]);
    for(const status of ['PICKED_UP','DELIVERED'])
      for(const [i,id] of orders.entries()) await change(id,assigned[i],status);
    for(const [i,id] of orders.entries()){
      const final=await api('/orders/'+id,customers[i]);
      assert.equal(final.status,'DELIVERED');
      assert.equal(final.payment_status,'PAID');
      assert.equal(final.rider_id,assigned[i].id);
    }
    const label=surge?'surge':'normal';
    report[label]={idleMeters:distance,busyMeters:distance+gap,orders,distinctRiders:new Set(assigned).size,delivered:2};
    console.log('PASS',label,report[label]);
  }
}

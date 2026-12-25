import { createHmac, randomUUID } from 'node:crypto';
import assert from 'node:assert/strict';

const base = 'http://127.0.0.1:8080/api';
const secret = process.env.WEBHOOK_SECRET;
assert(secret, 'Set WEBHOOK_SECRET in the root .env file');
async function post(path, data, expected, headers = {}) {
  const response = await fetch(base + path, {
    method: 'POST', headers: {'Content-Type':'application/json', ...headers},
    body: typeof data === 'string' ? data : JSON.stringify(data)
  });
  const result = await response.json();
  assert.equal(response.status, expected, path + ' returned ' + response.status + ' ' + (result.error?.message ?? ''));
  return result;
}
const actors = await post('/eval/actors', {
  riders:0, customers:1, restaurants:1, rider_capacity:2, near:{lat:12.97,lng:77.59}
},200);
const restaurant = actors.restaurants[0];
const auth = actor => ({Authorization:'Bearer ' + actor.token});
const order = await post('/orders', {restaurant_id:restaurant.id,total:125.50},201,
  {...auth(actors.customers[0]), 'Idempotency-Key':randomUUID()});
const accept = expected => post('/orders/'+order.id+'/status',{status:'ACCEPTED'},expected,auth(restaurant));
await accept(409);
console.log('PASS unpaid acceptance blocked');
const raw = JSON.stringify({id:randomUUID(),type:'payment.succeeded',data:{order_id:order.id,amount:order.total}});
const t = Math.floor(Date.now()/1000);
const hex = createHmac('sha256',secret).update(t+'.'+raw).digest('hex');
const headers = {'X-Signature':'t='+t+',v1='+hex};
const webhook = '/payments/webhook';
await post(webhook,raw+' ',401,headers);
console.log('PASS altered body rejected');
assert.equal((await post(webhook,raw,200,headers)).payment_status,'PAID');
await post(webhook,raw,409,headers);
console.log('PASS payment recorded once and replay rejected');
assert.equal((await accept(200)).status,'ACCEPTED');
console.log('PASS restaurant accepted paid order',order.id);

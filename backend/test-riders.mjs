import assert from 'node:assert/strict';
import {setTimeout as wait} from 'node:timers/promises';

const base = 'http://127.0.0.1:8080/api';
async function request(path, actor, data, expected=200) {
  const headers = {'Content-Type':'application/json'};
  if (actor) headers.Authorization = 'Bearer ' + actor.token;
  const response = await fetch(base+path,{method:data?'POST':'GET',headers,body:JSON.stringify(data)});
  const body = await response.json();
  assert.equal(response.status,expected,path+' '+response.status+' '+(body.error?.message ?? ''));
  return body;
}
const near = {lat:12.9716,lng:77.5946};
const {riders:[first,second],customers:[customer]} = await request('/eval/actors',null,
  {riders:2,restaurants:0,customers:1,near,rider_capacity:2});
const path = '/riders/'+first.id+'/location';
assert.equal((await request(path,first)).online,false);
await request(path,null,near,401);
await request(path,second,near,403);
await request(path,customer,near,403);
await request(path,first,{lat:99,lng:77},400);
console.log('PASS authentication, ownership and validation');
const start = await request(path,first,near);
assert.equal(start.online,true);
await wait(5000);
const moved = await request(path,first,{...near,lat:12.972});
assert.ok(moved.last_seen_ms > start.last_seen_ms);
assert.equal((await request(path,first)).lat,12.972);
console.log('PASS movement after five seconds');
if (!process.argv.includes('--quick')) {
  console.log('Waiting 61 seconds without a ping...');
  await wait(61000);
  const offline = await request(path,first);
  assert.equal(offline.online,false);
  assert.equal(offline.lat,null);
  assert.equal((await request(path,first,near)).online,true);
  console.log('PASS offline and reconnect');
}

// Offline wiring test. Stop before sending any synthetic actor data.
import test from 'node:test';
import assert from 'node:assert/strict';
import child from 'node:child_process';
import {syncBuiltinESMExports} from 'node:module';
test('EC2 uses SSH for DB preflight and HTTPS for the evaluation profile',async t=>{
  process.argv=['node','run.mjs','evaluation','--ec2'];
  Object.assign(process.env,{TOMATO_SSH_KEY:'test.pem',TOMATO_EC2_IP:'192.0.2.1',WEBHOOK_SECRET:'fixture'});
  const ssh=t.mock.method(child,'execFileSync',(cmd,args,opts)=>{
    assert.equal(cmd,'ssh');
    assert(args.includes('ubuntu@192.0.2.1'));
    assert.match(args.at(-1),/docker compose exec -T db psql/);
    assert.match(opts.input,/WHERE false/);
    return '0\n';
  });
  syncBuiltinESMExports();
  const requests=t.mock.method(globalThis,'fetch',async (url,options)=>{
    assert.equal(options.redirect,'error');
    if(url==='https://tomato-live-api.duckdns.org/api/health') return Response.json({status:'UP'});
    assert.equal(url,'https://tomato-live-api.duckdns.org/api/eval/actors');
    const body=JSON.parse(options.body);
    assert.deepEqual([body.customers,body.riders,body.rider_capacity],[300,100,2]);
    throw Error('fixture stop');
  });
  await assert.rejects(import('./run.mjs'),/fixture stop/);
  assert.equal(ssh.mock.callCount(),1);
  assert.equal(requests.mock.callCount(),2);
});

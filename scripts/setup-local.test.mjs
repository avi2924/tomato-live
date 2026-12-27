import test from 'node:test';
import assert from 'node:assert/strict';
import {copyFileSync,mkdirSync,mkdtempSync,readFileSync,rmSync,writeFileSync} from 'node:fs';
import {spawnSync} from 'node:child_process';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {parseEnv} from 'node:util';

function fixture(t,input) {
  const root=mkdtempSync(join(tmpdir(),'tomato setup '));
  t.after(()=>rmSync(root,{recursive:true,force:true}));
  mkdirSync(join(root,'scripts'));
  const script=join(root,'scripts','setup-local.mjs');
  copyFileSync(new URL('setup-local.mjs',import.meta.url),script);
  copyFileSync(new URL('../.env.example',import.meta.url),join(root,'.env.example'));
  const file=join(root,'.env');
  if(input!==undefined) writeFileSync(file,input);
  return {root,read:()=>readFileSync(file,'utf8'),run:(status=0)=>{
    const p=spawnSync(process.execPath,[script],{encoding:'utf8',cwd:tmpdir()});
    assert.equal(p.status,status,p.stderr);
    return p.stdout+p.stderr;
  }};
}
test('fresh setup generates independent secrets once and never prints them',t=>{
  const f=fixture(t);
  const output=f.run();
  const text=f.read(), vars=parseEnv(text);
  const values=['POSTGRES_PASSWORD','RABBITMQ_DEFAULT_PASS','JWT_SECRET','WEBHOOK_SECRET'].map(k=>vars[k]);
  for(const v of values) assert(/^[0-9a-f]{64}$/.test(v)&&!output.includes(v));
  assert.equal(new Set(values).size,4);
  assert.equal(vars.GROQ_API_KEY,'');
  assert.equal(vars.ENABLE_EVAL,'true');
  f.run();
  assert(f.read()===text);
});
test('copied template initializes, including Windows line endings',t=>{
  const f=fixture(t,readFileSync(new URL('../.env.example',import.meta.url),'utf8').replace(/\r?\n/g,'\r\n'));
  f.run();
  assert.equal(parseEnv(f.read()).JWT_SECRET.length,64);
  assert(f.read().includes('\r\n'));
});
test('legacy placeholders repaired without rotating existing volume credentials or enabling eval',t=>{
  const keep='# custom\r\nEXTRA=ok\r\nPOSTGRES_PASSWORD=keep\r\nRABBITMQ_DEFAULT_PASS=keep\r\nENABLE_EVAL=false\r\nWEBHOOK_SECRET=local';
  const f=fixture(t,keep+'\r\nJWT_SECRET=your-generated-secret\r\nGROQ_API_KEY=your_actual_groq_api_key');
  f.run();
  assert(f.read().startsWith(keep));
  assert.equal(parseEnv(f.read()).GROQ_API_KEY,'');
  assert.equal(parseEnv(f.read()).JWT_SECRET.length,64);
});
test('preserves custom JWT, webhook and provider settings',t=>{
  const input='JWT_SECRET='+'a'.repeat(40)+'\nWEBHOOK_SECRET=local\nGROQ_API_KEY=custom';
  const f=fixture(t,input);
  f.run();
  assert(f.read().startsWith(input+'\n'));
});
test('rejects invalid or ambiguous values before writing',t=>{
  for(const input of ['JWT_SECRET=short','JWT_SECRET=\nJWT_SECRET=','ENABLE_EVAL=maybe']){
    const f=fixture(t,input);
    f.run(1);
    assert(f.read()===input);
  }
});

test('Docker Compose resolves both passwords from the generated root file',t=>{
  const f=fixture(t);
  f.run();
  const vars=parseEnv(f.read());
  const env={...process.env};
  for(const k of Object.keys(env)) {
    if (/^(POSTGRES_PASSWORD|RABBITMQ_DEFAULT_PASS|COMPOSE_.*)$/i.test(k)) delete env[k];
  }
  copyFileSync(new URL('../docker-compose.yml',import.meta.url),join(f.root,'docker-compose.yml'));
  const p=spawnSync('docker',['compose','config','--format','json'],{cwd:f.root,env,encoding:'utf8'});
  assert.equal(p.status,0,'Docker Compose v2 is required for configuration validation');
  const {postgres,rabbitmq}=JSON.parse(p.stdout).services;
  assert(postgres.environment.POSTGRES_PASSWORD===vars.POSTGRES_PASSWORD);
  assert(rabbitmq.environment.RABBITMQ_DEFAULT_PASS===vars.RABBITMQ_DEFAULT_PASS);
});

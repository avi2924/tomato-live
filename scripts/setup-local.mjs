// Use simple KEY=value lines shared by Spring properties, Docker Compose and Node.
import {randomBytes} from 'node:crypto';
import {existsSync, lstatSync, readFileSync, renameSync, unlinkSync, writeFileSync} from 'node:fs';

const file = new URL('../.env', import.meta.url);
const template = new URL('../.env.example', import.meta.url);
const generated = new Set(['JWT_SECRET','WEBHOOK_SECRET','POSTGRES_PASSWORD','RABBITMQ_DEFAULT_PASS']);

function setup() {
  const stat = lstatSync(file, {throwIfNoEntry:false});
  if (stat && !stat.isFile()) throw Error('Expected a regular root .env file.');
  const defaults = readFileSync(template,'utf8');
  const original = stat ? readFileSync(file,'utf8') : defaults;
  if (original.includes('\uFFFD') || original.includes('\0')) throw Error('Save .env as UTF-8 first.');
  const newline = original.includes('\r\n') ? '\r\n' : '\n';
  const lines = original.replace(/^\uFEFF/,'').split(/\r?\n/);
  for (const [,name,fallback] of defaults.matchAll(/^([A-Z_]+)=(.*)$/gm)) {
    const pattern = new RegExp('^\\s*(?:export\\s+)?'+name+'(?:[\\s=:]|$)');
    const matches = lines.filter(line => pattern.test(line));
    if (matches.length > 1) throw Error('Duplicate '+name+' in .env. Keep one definition.');
    const line = matches[0];
    const match = line?.match(/^\s*([A-Z_]+)\s*=(.*)$/);
    if (line && !match) throw Error('Use plain '+name+'=value syntax in .env.');
    let value = match ? match[2].trim() : fallback;
    if (name==='JWT_SECRET' && value==='your-generated-secret') value='';
    if (name==='GROQ_API_KEY' && value==='your_actual_groq_api_key') value='';
    if (generated.has(name) && !value) value=randomBytes(32).toString('hex');
    if (name==='JWT_SECRET' && (Buffer.byteLength(value)<32 || /[\s'"#\\]/.test(value)))
      throw Error('JWT_SECRET must be at least 32 bytes in plain unquoted form. Clear it to generate a new key. Existing tokens will expire on rotation.');
    if (name==='ENABLE_EVAL' && !/^(true|false)$/i.test(value))
      throw Error('Set ENABLE_EVAL to true or false.');
    if (!line) {
      lines.splice(lines.at(-1)==='' ? lines.length-1 : lines.length,0,name+'='+value);
    } else if (value!==match[2].trim()) {
      lines[lines.indexOf(line)] = name+'='+value;
    }
  }
  const content=lines.join(newline);
  if (stat && content===original) return 'Local settings already initialized.';
  const temp = new URL('.env.'+randomBytes(8).toString('hex'),file);
  writeFileSync(temp,content,{mode:0o600,flag:'wx'});
  try { renameSync(temp,file); }
  finally { if (existsSync(temp)) unlinkSync(temp); }
  return 'Initialized root .env for local development. Keep this file private.';
}
try { console.log(setup()); }
catch (err) { console.error(err.message); process.exitCode=1; }

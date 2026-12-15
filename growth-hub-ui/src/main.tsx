import React, {useEffect, useRef, useState} from 'react';
import {createRoot} from 'react-dom/client';
import './style.css';

type Member = {id:string;name:string;responsibility:string;active:boolean};
type Report = {id:string;weekId:string;status:string;title:string;summary:string;evidence:Record<string,unknown>};
type Feedback = {approvalStatus:string;executionStatus:string;label:string;message:string;attentionRequired:boolean};
type Task = {id:string;weekId:string;kind:string;targetId:string;title:string;reason:string;beforeText:string|null;afterText:string|null;sourceChoice?:string|null;status:string;revision:number;createdAt:string;expiresAt:string;executionDueAt:string|null;executionRetryAt?:string|null;decidedAt:string|null;completedAt:string|null;feedback:Feedback};
type Overview = {member:Member;reports:Report[];tasks:Task[];activeCount:number;limit:number;channelScore?:ChannelRating;socialDashboard?:SocialDashboard};
type Schedule = {day:number;reportTime:string;executionTime:string;enabled:boolean;revision:number;executionDay:number;editorialExpiryDay:number;editorialExpiryTime:string;thumbnailDay:number;thumbnailTime:string;thumbnailExpiryDay:number;thumbnailExpiryTime:string};
type AutomationHealth = {
 job:'REPORT'|'EXECUTION'|'DISCOVERY';
 consecutiveFailures:number;
 lastOutcome:'SUCCEEDED'|'FAILED'|'DEFERRED'|'SKIPPED'|null;
 lastCode:string|null;
 lastRunAt:string|null;
 blockedAt:string|null;
};
type BudgetBucket = {bucket:'DATA'|'ANALYTICS'|'REPORTING'|'SEARCH'|'UPLOAD'|'META';used:number;limit:number;standardLimit:number};
type ResourceHealth = {source:string;usedBytes:number;limitBytes:number;ratio:number;heapUsedBytes:number;heapCommittedBytes:number;heapMaxBytes:number;nonHeapUsedBytes:number;threads:number;gcCollections:number;gcMillis:number;heavyAllowed:boolean;lightAllowed:boolean};
type RunStats = {finishedAt:string;millis:number;requests:number;beforeBytes:number;afterBytes:number};
type StudioStats = {
 cpu?:number;peakBytes:number;cacheHits:number;cacheRequests:number;
 runs:Record<string,RunStats>;errors:Record<string,string>;
 cleanup?:{at:string;published:number;expiredDrafts:number}|null;
};
type Status = {
 performance?:StudioStats;
 memory?:ResourceHealth;
 testRun:AdminTestRun;
 schedule:Schedule;
 dryRun:boolean;
 schedulingAllowed:boolean;
 automationHealth:AutomationHealth[];
 apiBudget:{quotaDay:string;resetAt:string;buckets:BudgetBucket[]};
};
type Session = {mode:'member'|'admin';header:string;legacy?:boolean};
type LoginResult = {token:string;role:'member'|'admin';username:string;mustChangePassword:boolean;expiresAt:string};
type LoginProfile = {username:string;memberId:string|null;configured:boolean;mustChangePassword:boolean};
type Invite = {username:string;code:string;expiresAt:string};
const adminBase=(s:Session)=>s.legacy?'/admin/growth-hub':'/growth-hub/admin';
type Tab = 'tasks'|'reports'|'results'|'settings'|'channel'|'publications'|'comparison'|'suggestions';

const paths:Record<string,React.ReactNode> = {
 home:<><path d="m3 10 9-7 9 7v10a1 1 0 0 1-1 1h-5v-7H9v7H4a1 1 0 0 1-1-1z"/></>,
 channel:<><rect x="3" y="3" width="18" height="18" rx="5"/><path d="M7 16v-3m5 3V8m5 8v-6"/></>,
 chart:<><path d="M3 3v18h18M7 15l4-4 4 2 6-7"/><path d="M17 6h4v4"/></>,
 check:<><circle cx="12" cy="12" r="9"/><path d="m8 12 3 3 5-6"/></>,
 settings:<><circle cx="12" cy="12" r="3"/><path d="M12 2v3m0 14v3M2 12h3m14 0h3M5 5l2 2m10 10 2 2M5 19l2-2M17 7l2-2"/><circle cx="12" cy="12" r="7"/></>,
 refresh:<><path d="M20 11a8 8 0 0 0-14-5L3 9m0-5v5h5m-4 4a8 8 0 0 0 14 5l3-3m0 5v-5h-5"/></>,
 arrow:<path d="m9 18 6-6-6-6"/>,
 spark:<><path d="M12 2 9 9l-7 3 7 3 3 7 3-7 7-3-7-3z"/><path d="M19 2v4m-2-2h4"/></>,
 clock:<><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></>,
 close:<path d="m6 6 12 12M18 6 6 18"/>,
 users:<><circle cx="9" cy="8" r="3"/><path d="M3 20v-2a6 6 0 0 1 12 0v2m1-15a3 3 0 0 1 0 6m2 3a5 5 0 0 1 3 5"/></>,
 logout:<><path d="M10 4H4v16h6m4-4 4-4-4-4m-5 4h12"/></>,
 film:<><rect x="3" y="4" width="18" height="16" rx="3"/><path d="m10 8 6 4-6 4z"/></>,
 menu:<><path d="M4 6h16M4 12h16M4 18h16"/></>,
 warning:<><path d="M12 3 2 21h20z"/><path d="M12 9v4m0 4h.01"/></>,
 link:<><path d="M10 13.5a4 4 0 0 0 5.7 0l3.2-3.2a4 4 0 0 0-5.7-5.7l-2.1 2.1"/><path d="M14 10.5a4 4 0 0 0-5.7 0l-3.2 3.2a4 4 0 0 0 5.7 5.7l2.1-2.1"/></>,
 lock:<><rect x="5" y="10" width="14" height="11" rx="2"/><path d="M8 10V7a4 4 0 0 1 8 0v3"/></>,
 copy:<><rect x="8" y="8" width="12" height="12" rx="2"/><path d="M16 8V4H4v12h4"/></>
};
function Icon({name,size=21}:{name:string;size?:number}) {return <svg aria-hidden="true" width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round">{paths[name]||paths.spark}</svg>}
const formats={
 decimal:new Intl.NumberFormat('it-IT',{maximumFractionDigits:1}),
 usd:new Intl.NumberFormat('it-IT',{style:'currency',currency:'USD'}),
 dateTime:new Intl.DateTimeFormat('it-IT',{dateStyle:'medium',timeStyle:'short',timeZone:'Europe/Rome'}),
 dayMonth:new Intl.DateTimeFormat('it-IT',{day:'numeric',month:'short',timeZone:'Europe/Rome'}),
 reportDate:new Intl.DateTimeFormat('it-IT',{day:'numeric',month:'short',year:'numeric',timeZone:'UTC'}),
 percent:new Intl.NumberFormat('it-IT',{style:'percent',maximumFractionDigits:2}),
 storyDate:new Intl.DateTimeFormat('it-IT',{weekday:'long',day:'numeric',month:'long',timeZone:'Europe/Rome'}),
 integer:new Intl.NumberFormat('it-IT',{maximumFractionDigits:0}),
};
const formatDate=(s?:string|null)=>{if(!s)return '—';const date=new Date(s);return Number.isNaN(date.getTime())?'—':formats.dateTime.format(date)};
const isRelaunch=(task:Task)=>task.kind==='VIDEO_DESCRIPTION'&&task.reason.startsWith('Rilancio del catalogo.');
const nameInitials=(s:string)=>s.split(' ').map(x=>x[0]).slice(0,2).join('').toUpperCase();
const kindLabel=(t:Task)=>isRelaunch(t)?'Rilancio YouTube':(({MANUAL:'Attività manuale',VIDEO_TITLE:'Titolo YouTube',VIDEO_THUMBNAIL:'Copertina YouTube',VIDEO_DESCRIPTION:'Descrizione YouTube',COMMENT_REPLY:'Commenti YouTube',IG_COMMENT_REPLY:'Risposta Instagram',IG_COMMENT_HIDE:'Nascondi commento Instagram',IG_CAPTION_EDIT:'Caption Reel in coda',PLAYLIST_CREATE:'Nuova playlist',PLAYLIST_ADD:'Aggiunta a playlist',PLAYLIST_MOVE:'Ordine playlist',LOCALIZATION_ADD:'Titolo e descrizione tradotti',CAPTION_ADD:'Sottotitoli tradotti'} as Record<string,string>)[t.kind]||'Attività');
const state=(t:Task)=>t.feedback?.executionStatus||t.status;
const expired=(t:Task)=>!!t.expiresAt&&Date.parse(t.expiresAt)<=Date.now();
const pending=(t:Task)=>t.status==='PENDING'&&!expired(t);
const ongoing=(t:Task)=>['APPROVED','EXECUTING'].includes(t.status)&&!(t.kind==='MANUAL'&&expired(t));
const dayCount=(t:Task)=>Math.max(0,Math.ceil((Date.parse(t.expiresAt)-Date.now())/86400000));
function tone(t:Task){if(t.feedback.attentionRequired||t.status==='EXPIRED'||(t.status==='PENDING'&&expired(t)))return 'warn';if(['SUCCEEDED','COMPLETED'].includes(state(t)))return 'good';if(state(t)==='FAILED')return 'warn';return 'neutral'}
async function api<T>(url:string,session:Session,method='GET',body?:unknown,signal?:AbortSignal):Promise<T>{
 const headers:Record<string,string>={'Accept':'application/json'};
 if(session.legacy){headers.Authorization=session.header;headers['X-Growth-Admin']='true'}else if(session.header)headers['X-Growth-Token']=session.header;
 if(body!==undefined)headers['Content-Type']='application/json';
 const response=await fetch(url,{method,headers,signal,cache:'no-store',credentials:'omit',body:body===undefined?undefined:JSON.stringify(body)});
 if(!response.ok){
  if(url.includes('/automation/tests')&&response.status===409){
   const problem=await response.json().catch(()=>null);
   const detail=problem?.message||problem?.detail||problem?.error;
   if(typeof detail==='string'&&detail.length<250)throw Error(detail);
   throw Error('Test non disponibile: verifica memoria, schedulazioni e stato della richiesta.');
  }
  if(response.status===401||response.status===403)throw Error(url.endsWith('/session/first-access')?'Invito non valido, scaduto o già utilizzato. Chiedi un nuovo invito all’amministratore.':'Accesso non valido o autorizzazione mancante.');
  if(response.status===400)throw Error('Controlla i dati inseriti. La password iniziale deve avere almeno 12 caratteri, quella nuova almeno 14.');
  if(response.status===409)throw Error('La proposta è cambiata, scaduta o ha raggiunto il limite. Aggiorna la schermata.');
  if(response.status===404)throw Error('Elemento non disponibile. Potrebbe essere stato rimosso.');
  throw Error('Il servizio non è disponibile in questo momento. Riprova.');
 }
 if(!response.headers.get('content-type')?.includes('application/json'))throw Error('Accesso non valido. Verifica le credenziali.');
 return response.json();
}
type AdminTestStep={job:string;state:string;detail:string;startedAt:string|null;finishedAt:string|null};
type AdminTestRun={id:string|null;weekId:string|null;steps:AdminTestStep[];createdAt:string|null};
const testJobs=[['REPORT','Report e verifica settimana'],['RECENT','Video ultimi 28 giorni'],['MID','Video da 28 giorni a 4 mesi'],['HISTORICAL','Rilancio storico'],['THUMBNAILS','Copertine Filippo'],['RESULTS','Risultati Growth Hub']] as const;
const testStates:Record<string,string>={QUEUED:'In coda',WAITING_RUNNER:'In attesa di ChatGPT',RUNNING:'In esecuzione',REUSED:'Report riutilizzato',SUCCEEDED:'Completato',FAILED:'Fallito',BLOCKED:'Bloccato',EXPIRED:'Scaduto',CANCELLED:'Annullato'};
// Schedule the next request only after the previous one finishes.
function pollVisible(delay:number,refresh:(signal:AbortSignal)=>Promise<void>,immediate=true){
 let timer:number|undefined;
 let request:AbortController|undefined;
 const tick=async()=>{
  if(document.hidden||request)return;
  const current=new AbortController();
  request=current;
  try{await refresh(current.signal)}
  finally{
   if(request===current){
    request=undefined;
    timer=window.setTimeout(tick,delay);
   }
  }
 };
 const stop=()=>{
  window.clearTimeout(timer);
  request?.abort();
  request=undefined;
 };
 const visibility=()=>{stop();if(!document.hidden)void tick()};
 document.addEventListener('visibilitychange',visibility);
 if(immediate)void tick();
 else if(!document.hidden)timer=window.setTimeout(tick,delay);
 return()=>{document.removeEventListener('visibilitychange',visibility);stop()};
}
function StudioPerformance({stats}:{stats:StudioStats}){
 const mib=(bytes:number)=>Math.round(bytes/1048576);
 const runs=Object.entries(stats.runs);
 return <section className="panel studio-stats">
  <div className="panel-heading"><Icon name="chart"/><h3>Prestazioni</h3></div>
  <p className="muted">Dall’ultimo avvio del servizio. I valori si aggiornano ogni 30 secondi.</p>
  <dl>
   <div><dt>Picco RAM osservato</dt><dd>{mib(stats.peakBytes)} MiB</dd></div>
   <div><dt>CPU del processo</dt><dd>{stats.cpu==null?'—':formats.percent.format(stats.cpu)}</dd></div>
   <div><dt>Risposte dalla cache</dt><dd>{stats.cacheRequests?formats.percent.format(stats.cacheHits/stats.cacheRequests):'—'}</dd></div>
  </dl>
  <h4>Ultime elaborazioni</h4>
  {!runs.length&&<p className="muted">Nessuna elaborazione misurata dall’avvio.</p>}
  {runs.map(([name,r])=><div key={name} className="member-row"><div className="member-info">
   <strong>{name}</strong><small>{formatDate(r.finishedAt)} · {formats.integer.format(r.millis)} ms</small>
   <small>RAM {mib(r.beforeBytes)} → {mib(r.afterBytes)} MiB · {r.requests} richieste conteggiate nel budget API</small>
  </div></div>)}
  <p className="muted">{stats.cleanup
   ? 'Pulizia Instagram del '+formatDate(stats.cleanup.at)+' · Immagini rimosse da '+stats.cleanup.published+' storie pubblicate e '+stats.cleanup.expiredDrafts+' bozze scadute.'
   : 'Nessuna pulizia Instagram registrata dall’avvio.'}</p>
  {Object.entries(stats.errors).map(([name,error])=><div key={name} className="notice">Fonte {name} · {error}</div>)}
 </section>
}

function AutomationTests({session,status,setRun}:{session:Session;status:Status;setRun:(next:AdminTestRun)=>void}){
 const {testRun:run,memory:health,schedulingAllowed:allowed}=status;
 const [error,setError]=useState('');
 const [sending,setSending]=useState(false);
 const url=adminBase(session)+'/automation/tests';
 const active=!!run?.steps.some(s=>['QUEUED','WAITING_RUNNER','RUNNING'].includes(s.state));
 const cancellable=!!run?.steps.some(s=>s.state==='WAITING_RUNNER')&&!run?.steps.some(s=>s.state==='RUNNING');
 useEffect(()=>{
  if(!active||sending)return;
  return pollVisible(5000,async signal=>{
   try{
    const next=await api<AdminTestRun>(url,session,'GET',undefined,signal);
    if(!signal.aborted)setRun(next);
   }catch(e){if(!signal.aborted)setError(e instanceof Error?e.message:'Stato test non disponibile')}
  },false);
 },[url,session,active,sending,setRun]);
 async function cancel(){
  if(!run?.id||!cancellable)return;
  setSending(true);setError('');
  try{setRun(await api<AdminTestRun>(url+'/'+run.id+'/cancel',session,'POST'))}
  catch(e){setError(e instanceof Error?e.message:'Annullamento non riuscito')}
  finally{setSending(false)}
 }
 async function start(job:string){
  setSending(true);setError('');
  try{setRun(await api<AdminTestRun>(url+'/'+job,session,'POST'))}
  catch(e){setError(e instanceof Error?e.message:'Richiesta non riuscita')}
  finally{setSending(false)}
 }
 return <section className="panel"><div className="panel-heading"><Icon name="refresh"/><h3>Test automazioni</h3></div>
  <p className="muted">Esecuzione straordinaria senza modificare la pianificazione. Le proposte restano da approvare; gli step esterni attendono un runner ChatGPT connesso.</p>
  {health&&<div className="schedule-group"><h4>Salute applicativa</h4>
    <p>Memoria {health.source}: {(health.usedBytes/1048576).toFixed(0)} / {(health.limitBytes/1048576).toFixed(0)} MiB ({(health.ratio*100).toFixed(1)}%)</p>
    <progress max={1} value={Math.min(1,health.ratio)} style={{width:'100%'}}/>
    <p className="muted">Heap {(health.heapUsedBytes/1048576).toFixed(0)} / {(health.heapMaxBytes/1048576).toFixed(0)} MiB · Heap committed {(health.heapCommittedBytes/1048576).toFixed(0)} MiB · Non-heap {(health.nonHeapUsedBytes/1048576).toFixed(0)} MiB</p>
    <p className="muted">{health.threads} thread · GC: {health.gcCollections} raccolte, {(health.gcMillis/1000).toFixed(1)} s totali</p>
    <p>Attività leggere: {health.lightAllowed?'disponibili':'bloccate'} · Attività pesanti: {health.heavyAllowed?'disponibili':'bloccate'}</p>
  </div>}
  {error&&<div role="alert" className="notice">{error}</div>}
  {run?.id&&<p className="muted">Ultima richiesta: {formatDate(run.createdAt)}</p>}
  {testJobs.map(([job,label])=>{const step=run?.steps.find(s=>s.job===job);return <div key={job} className="member-row"><div className="member-info"><strong>{label}</strong><small>{step?testStates[step.state]||step.state:'Non richiesto'}{step?.finishedAt?' · '+formatDate(step.finishedAt):''}</small>{step?.detail&&<small>{step.detail}</small>}</div><div className="member-actions"><button type="button" disabled={!run||!allowed||active||sending||health?.lightAllowed===false} onClick={()=>void start(job)}>Esegui test</button></div></div>})}
  <button type="button" className="primary full" disabled={!run||!allowed||active||sending||health?.lightAllowed===false} onClick={()=>void start('ALL')}>Esegui test completo</button>
  {cancellable&&<button type="button" className="full" disabled={sending} onClick={()=>void cancel()}>Annulla test in attesa</button>}
 </section>
}
function validateChosenPassword(password:string,confirmation:string){
 if(password.length<14)throw Error('La password deve contenere almeno 14 caratteri.');
 if(new TextEncoder().encode(password).length>72)throw Error('La password è troppo lunga: usa al massimo 72 byte.');
 if(password!==confirmation)throw Error('Le due password non coincidono.');
}
function extractInvite(input:string,username:string){
 const value=input.trim();
 if(/^[A-Za-z0-9_-]{43}$/.test(value))return value;
 try{
  const url=new URL(value);
  if(url.origin!==location.origin||!['/hub','/hub/','/hub/index.html'].includes(url.pathname))throw Error();
  const params=new URLSearchParams(url.hash.slice(1));
  const code=params.get('invite'),owner=params.get('user');
  if(owner?.toLowerCase()!==username)throw Error('Il link di invito non corrisponde al nome utente.');
  if(code&&/^[A-Za-z0-9_-]{43}$/.test(code))return code;
 }catch(e){if(e instanceof Error&&e.message==='Il link di invito non corrisponde al nome utente.')throw e}
 throw Error('Incolla il link personale completo oppure il codice di invito.');
}
const automationNames = {REPORT:'Raccolta dei report',EXECUTION:'Esecuzione delle azioni',DISCOVERY:'Rilancio del catalogo'};
const budgetNames = {DATA:'YouTube Data',ANALYTICS:'YouTube Analytics',REPORTING:'YouTube Reporting',SEARCH:'Ricerche YouTube',UPLOAD:'Caricamenti YouTube',META:'Meta · Growth Hub'};
const runLabels = {SUCCEEDED:'Completata',FAILED:'Fallita',DEFERRED:'Rinviata per budget API',SKIPPED:'Nessuna azione applicata'};
const runReasons:Record<string,string> = {
 NOT_CONNECTED:'Connessione YouTube mancante',API_BUDGET:'Limite locale raggiunto',
 INTERRUPTED:'Esecuzione interrotta',PARTIAL_SOURCES:'Alcune fonti non erano disponibili',
 REPORT_UNAVAILABLE:'Report non disponibile',BATCH_INCOMPLETE:'Uno o più interventi richiedono verifica',
 DISCOVERY_UNAVAILABLE:'Analisi del catalogo non disponibile',NO_CANDIDATES:'Nessun nuovo collegamento da proporre'
};
function AutomationStatus({status,busy,onResume}:{status:Status;busy:boolean;onResume:()=>void}){
 const blocked=status.automationHealth.filter(job=>job.blockedAt);
 return <>
  <section className="panel">
   <div className="panel-heading"><Icon name="warning"/><h3>Stato delle automazioni</h3></div>
   {blocked.length>0&&<div className="notice" role="alert">
    <Icon name="warning" size={18}/><div>
     <strong>Schedulazioni del Growth Hub bloccate</strong>
     <p>Tre esecuzioni consecutive fallite. Blocco attivo dal {formatDate(blocked[0].blockedAt)}.</p>
    </div>
   </div>}
   {status.automationHealth.map(job=><div key={job.job} className="member-row">
    <div className="member-info">
     <strong>{automationNames[job.job]}</strong>
     <small>{job.consecutiveFailures}/3 fallimenti consecutivi</small>
     <small>{job.lastOutcome?runLabels[job.lastOutcome]:'In attesa della prima esecuzione'}
      {job.lastRunAt&&' · '+formatDate(job.lastRunAt)}
      {job.lastCode&&runReasons[job.lastCode]&&' · '+runReasons[job.lastCode]}</small>
    </div>
   </div>)}
   {blocked.length>0&&<button type="button" className="secondary full" onClick={onResume} disabled={busy}>Rimuovi il blocco</button>}
  </section>
  <section className="panel">
   <div className="panel-heading"><Icon name="chart"/><h3>Budget API giornaliero</h3></div>
   <p>Consumo rilevato da questa app. Prossimo azzeramento {formatDate(status.apiBudget.resetAt)}.</p>
   {status.apiBudget.buckets.map(bucket=><div key={bucket.bucket} className="member-row">
    <div className="member-info">
     <strong>{budgetNames[bucket.bucket]}</strong>
     <small>{bucket.used} / {bucket.limit} {bucket.bucket==='DATA'?'unità':'chiamate'}</small>
     {bucket.standardLimit<bucket.limit&&<small>Fino a {bucket.standardLimit} {bucket.bucket==='DATA'?'unità':'chiamate'} per le letture ordinarie</small>}
    </div>
   </div>)}
  </section>
 </>;
}
function Brand(){return <div className="brand"><img className="brand-logo" src="/hub/brand-logo.png" alt="" width="28" height="38"/><strong>Chewbecca<span> Studio</span></strong></div>}
function LoginBrand(){return <div className="login-brand"><img src="/hub/brand-logo.png" alt="" width="76" height="104"/><strong>Chewbecca Studio</strong><span>Growth Hub</span></div>}
function App(){
 const [session,setSession]=useState<Session|null>(null);
 const [legacy,setLegacy]=useState(false),[initial,setInitial]=useState<LoginResult|null>(null);
 const [firstMode,setFirstMode]=useState(false),[inviteCode,setInviteCode]=useState(''),[issuedInvite,setIssuedInvite]=useState<Invite|null>(null);
 const [user,setUser]=useState(''),[password,setPassword]=useState(''),[passwordAgain,setPasswordAgain]=useState('');
 const [data,setData]=useState<Overview|null>(null),[members,setMembers]=useState<Member[]>([]),[profile,setProfile]=useState('');
 const [config,setConfig]=useState<Status|null>(null);
 const [tab,setTab]=useState<Tab>('tasks'),[filter,setFilter]=useState<'all'|'pending'|'ongoing'>('all');
 const [busy,setBusy]=useState(false),[error,setError]=useState(''),[toast,setToast]=useState('');
 const [selected,setSelected]=useState<Task|null>(null),[confirm,setConfirm]=useState<'APPROVED'|'REJECTED'|'DONE'|null>(null);
 const [coverChoice,setCoverChoice]=useState<string|null>(null);
 useEffect(()=>{setCoverChoice(null)},[selected?.id]);
 const [accounts,setAccounts]=useState<LoginProfile[]>([]),[resetting,setResetting]=useState<LoginProfile|null>(null),[resetValue,setResetValue]=useState('');
 const runId=useRef(0);
 const timer=useRef<number|undefined>(undefined);
 const notify=(s:string)=>{setToast(s);window.clearTimeout(timer.current);timer.current=window.setTimeout(()=>setToast(''),3600)};
 useEffect(()=>{
  const fragment=new URLSearchParams(location.hash.slice(1));
  const username=fragment.get('user'),code=fragment.get('invite');
  if(username&&code){setUser(username);setInviteCode(code);setFirstMode(true);history.replaceState(null,'',location.pathname+location.search)}
  return ()=>{window.clearTimeout(timer.current);runId.current++}
 },[]);
 // Reveal below-the-fold content only when it enters the viewport. Never hide content
 // while waiting for an observer, and respect the system's reduced-motion preference.
 useEffect(()=>{
  if(!session||!data||typeof IntersectionObserver==='undefined'||window.matchMedia('(prefers-reduced-motion: reduce)').matches)return;
  const root=document.querySelector('.tab-content');
  if(!root)return;
  const observer=new IntersectionObserver(entries=>{
   for(const entry of entries){
    if(!entry.isIntersecting)continue;
    const element=entry.target as HTMLElement;
    element.dataset.revealed='true';
    observer.unobserve(element);
    if(typeof element.animate==='function'&&!window.matchMedia('(prefers-reduced-motion: reduce)').matches)
      element.animate([{opacity:.55,transform:'translateY(12px)'},{opacity:1,transform:'translateY(0)'}],{duration:320,easing:'cubic-bezier(.2,.8,.2,1)'});
   }
  },{threshold:.12});
  root.querySelectorAll<HTMLElement>('.task-card,.outcome-report,.story-day,.cover-card,.panel').forEach(element=>{
   if(element.dataset.revealed)return;
   if(element.getBoundingClientRect().top<window.innerHeight)element.dataset.revealed='true';
   else observer.observe(element);
  });
  return ()=>observer.disconnect();
 },[session,data,tab,filter]);
 useEffect(()=>{
  if(!selected)return;
  const previous=document.activeElement as HTMLElement|null,overflow=document.body.style.overflow;
  document.body.style.overflow='hidden';
  const frame=requestAnimationFrame(()=>document.querySelector<HTMLElement>('.sheet')?.focus({preventScroll:true}));
  return ()=>{cancelAnimationFrame(frame);document.body.style.overflow=overflow;if(previous?.isConnected)previous.focus({preventScroll:true})};
 },[selected?.id]);
 useEffect(()=>{
  if(!selected)return;
  const onKey=(event:KeyboardEvent)=>{
   if(event.key==='Escape'&&!busy){setSelected(null);setConfirm(null)}
   if(event.key!=='Tab')return;
   const sheet=document.querySelector<HTMLElement>('.sheet');
   const controls=Array.from(sheet?.querySelectorAll<HTMLElement>('button:not([disabled]),a[href],input:not([disabled]),select:not([disabled])')||[]);
   const first=controls[0],last=controls[controls.length-1];
   if(!first||!last)return;
   if(event.shiftKey&&(document.activeElement===first||document.activeElement===sheet)){event.preventDefault();last.focus()}
   else if(!event.shiftKey&&document.activeElement===last){event.preventDefault();first.focus()}
  };
  document.addEventListener('keydown',onKey);
  return ()=>document.removeEventListener('keydown',onKey);
 },[selected?.id,busy]);
 const [detail,setDetail]=useState<{overview:Overview;reports:Report[];failed?:boolean}|null>(null);
 useEffect(()=>{
  if(!session||!data||tab!=='reports'||data.member.id==='pietro')return;
  if(detail?.overview===data&&!detail.failed)return;
  const abort=new AbortController();
  const base=session.mode==='admin'?adminBase(session)+'/members/'+encodeURIComponent(data.member.id):'/growth-hub/me';
  api<Report[]>(base+'/reports',session,'GET',undefined,abort.signal)
   .then(reports=>{if(!abort.signal.aborted)setDetail({overview:data,reports})})
   .catch(()=>{if(!abort.signal.aborted)setDetail({overview:data,reports:[],failed:true})});
  return()=>abort.abort();
 },[session,data,tab]);
 const testRevision=useRef(0);
 const updateTest=React.useCallback((testRun:AdminTestRun)=>{
  testRevision.current++;
  setConfig(current=>current?{...current,testRun}:current);
 },[]);
 useEffect(()=>{
  if(session?.mode!=='admin'||tab!=='settings')return;
  return pollVisible(30000,async signal=>{
   const revision=testRevision.current;
   try{
    const status=await api<Status>(adminBase(session)+'/status',session,'GET',undefined,signal);
    if(signal.aborted)return;
    // Preserve unsaved schedule edits and newer test actions.
    const newerTest=revision!==testRevision.current;
    setConfig(current=>current?{...status,schedule:current.schedule,
     testRun:newerTest?current.testRun:status.testRun}:status);
   }catch{/* Leave the last successful status visible. */}
  });
 },[session,tab]);
 async function load(s:Session,id?:string,show=true){
  const rid=++runId.current;if(show)setBusy(true);setError('');
  try{
   if(s.mode==='admin'){
    const [list,status,logins]=await Promise.all([api<Member[]>(adminBase(s)+'/members',s),api<Status>(adminBase(s)+'/status',s),api<LoginProfile[]>(adminBase(s)+'/accounts',s)]);
    const target=id||list.find(m=>m.id==='simone')?.id||list[0]?.id;
    if(!target)throw Error('Nessun profilo disponibile.');
    const next=await api<Overview>(adminBase(s)+'/members/'+encodeURIComponent(target)+'/summary',s);
    if(rid!==runId.current)return;
    setMembers(list);setAccounts(logins);setConfig(status);setProfile(target);setData(next);
   }else{
    const next=await api<Overview>('/growth-hub/me/summary',s);
    if(rid!==runId.current)return;
    setProfile(next.member.id);setData(next);setMembers([]);setConfig(null);
   }
   setSession(s);setUser('');setPassword('');setPasswordAgain('');
  }catch(e){if(rid===runId.current)setError(e instanceof Error?e.message:'Errore imprevisto')}
  finally{if(rid===runId.current)setBusy(false)}
 }
 async function login(e:React.FormEvent){e.preventDefault();setError('');setBusy(true);
  try{
   if(legacy){
    await load({mode:'admin',legacy:true,header:'Basic '+btoa(String.fromCharCode(...new TextEncoder().encode(user+':'+password)))});
    setTab('settings');
   }else if(firstMode){
    validateChosenPassword(password,passwordAgain);
    const username=user.trim().toLowerCase(),code=extractInvite(inviteCode,username);
    const r=await api<LoginResult>('/growth-hub/session/first-access',{mode:'member',header:''},'POST',{username,code,password});
    setFirstMode(false);setInviteCode('');setPassword('');setPasswordAgain('');setTab('tasks');await load({mode:r.role,header:r.token});
   }else{
    setTab('tasks');
    const r=await api<LoginResult>('/growth-hub/session/login',{mode:'member',header:''},'POST',{username:user.trim().toLowerCase(),password});
    setPassword('');setPasswordAgain('');
    if(r.mustChangePassword){setInitial(r);return}
    await load({mode:r.role,header:r.token});
   }
  }catch(e){setError(e instanceof Error?e.message:'Credenziali non valide.')}
  finally{setBusy(false)}
 }
 async function changeInitial(e:React.FormEvent){e.preventDefault();if(!initial)return;
  try{validateChosenPassword(password,passwordAgain)}catch(e){setError(e instanceof Error?e.message:'Controlla la password.');return}
  setBusy(true);setError('');
  try{
   const r=await api<LoginResult>('/growth-hub/session/password',{mode:initial.role,header:initial.token},'POST',{password});
   setInitial(null);setPassword('');setPasswordAgain('');await load({mode:r.role,header:r.token});
  }catch(e){setError(e instanceof Error?e.message:'Cambio password non riuscito.')}
  finally{setBusy(false)}
 }
 function logout(){
  if(session&&!session.legacy)void api('/growth-hub/session/logout',session,'POST').catch(()=>{});
  if(initial)void api('/growth-hub/session/logout',{mode:initial.role,header:initial.token},'POST').catch(()=>{});
  runId.current++;setSession(null);setInitial(null);setData(null);setDetail(null);setMembers([]);setAccounts([]);setConfig(null);setProfile('');setSelected(null);setResetting(null);setResetValue('');setPassword('');setPasswordAgain('');setUser('');setError('');setToast('');setBusy(false);setTab('tasks');setLegacy(false);setFirstMode(false);setInviteCode('');setIssuedInvite(null)
 }
 async function decide(){
  if(!session||session.mode!=='member'||!selected||!confirm)return;
  setBusy(true);setError('');
  try{
   await api('/growth-hub/tasks/'+encodeURIComponent(selected.id)+'/decision',session,'POST',{revision:selected.revision,decision:confirm,choice:selected.kind==='VIDEO_THUMBNAIL'&&confirm==='APPROVED'?coverChoice:undefined});
   notify(confirm==='REJECTED'?'Proposta scartata.':confirm==='DONE'?'Attività completata.':'Proposta approvata.');
   setConfirm(null);setSelected(null);await load(session,profile,false);
  }catch(e){setError(e instanceof Error?e.message:'Operazione non riuscita');setConfirm(null)}
  finally{setBusy(false)}
 }
 async function saveSchedule(e:React.FormEvent){e.preventDefault();if(!session||session.mode!=='admin'||!config)return;
  setBusy(true);setError('');
  try{
   const updated=await api<Schedule>(adminBase(session)+'/schedule',session,'PUT',config.schedule);
   setConfig(current=>current?{...current,schedule:updated,schedulingAllowed:updated.enabled&&!current.automationHealth.some(job=>job.blockedAt)}:current);
   notify('Pianificazione salvata.');
  }
  catch(e){setError(e instanceof Error?e.message:'Errore');}finally{setBusy(false)}
 }
 async function resumeAutomation(){
  if(!session||session.mode!=='admin')return;
  setBusy(true);setError('');
  try{
   const updated=await api<Status>(adminBase(session)+'/automation/resume',session,'POST');
   setConfig(updated);
   notify(updated.schedulingAllowed?'Schedulazioni riattivate.':'Blocco rimosso. La pianificazione è ancora in pausa.');
  }catch(e){setError(e instanceof Error?e.message:'Riattivazione non riuscita.')}
  finally{setBusy(false)}
 }
 async function createInvite(account:LoginProfile){
  if(!session||session.mode!=='admin')return;
  setBusy(true);setError('');setIssuedInvite(null);
  try{const invite=await api<Invite>(adminBase(session)+'/accounts/'+encodeURIComponent(account.username)+'/invite',session,'POST');setIssuedInvite(invite);notify('Invito creato. Condividilo solo con il destinatario.')}
  catch(e){setError(e instanceof Error?e.message:'Invito non creato')}
  finally{setBusy(false)}
 }
 async function provision(e:React.FormEvent){e.preventDefault();if(!session||session.mode!=='admin'||!resetting)return;
  if(resetting.configured&&!window.confirm('La sessione attuale sarà revocata. Impostare una nuova password iniziale?'))return;
  setBusy(true);setError('');
  try{await api(adminBase(session)+'/accounts/'+encodeURIComponent(resetting.username),session,'PUT',{password:resetValue});setResetting(null);setResetValue('');notify('Password iniziale impostata.');await load(session,profile,false)}
  catch(e){setError(e instanceof Error?e.message:'Errore')}finally{setBusy(false)}
 }
 async function revoke(account:LoginProfile){if(!session||session.mode!=='admin'||!window.confirm('Disattivare l’accesso di '+account.username+'?'))return;
  setBusy(true);setError('');try{await api(adminBase(session)+'/accounts/'+encodeURIComponent(account.username)+'/disable',session,'POST');setResetting(null);setResetValue('');notify('Accesso disattivato.');await load(session,profile,false)}catch(e){setError(e instanceof Error?e.message:'Errore')}finally{setBusy(false)}
 }
 const isAdmin=session?.mode==='admin';
 if(initial)return <main className="login-page"><LoginBrand/><section className="login-box"><h2>Cambia password</h2><form onSubmit={changeInitial}><label>Nuova password<input type="password" autoComplete="new-password" value={password} onChange={e=>setPassword(e.target.value)} minLength={14} required/></label><label>Conferma password<input type="password" autoComplete="new-password" value={passwordAgain} onChange={e=>setPasswordAgain(e.target.value)} minLength={14} required/></label>{error&&<div className="error" role="alert">{error}</div>}<button className="primary full" disabled={busy}>{busy?'Salvataggio…':'Salva ed entra'}</button><button type="button" className="secondary full" onClick={logout}>Torna al login</button></form></section></main>;
 if(!session||!data)return <main className="login-page"><LoginBrand/><section className="login-box"><h2>{legacy?'Configurazione iniziale':firstMode?'Crea la tua password':'Accedi'}</h2>{(legacy||firstMode)&&<p className="muted">{legacy?'Usa le credenziali dell’amministratore esistente di Chewbecca Studio per configurare gli accessi.':firstMode?'Usa il tuo invito personale e scegli la password.':''}</p>}<form onSubmit={login} style={{marginTop:20}}><label>Nome utente<input autoComplete="username" autoCapitalize="none" spellCheck={false} value={user} onChange={e=>setUser(e.target.value)} required/></label>{firstMode&&!legacy&&<label>Link o codice di invito<input placeholder="Incolla il tuo invito" autoComplete="off" autoCapitalize="none" spellCheck={false} value={inviteCode} onChange={e=>setInviteCode(e.target.value)} required/></label>}<label>{firstMode&&!legacy?'Scegli password':'Password'}<input type="password" autoComplete={firstMode&&!legacy?'new-password':'current-password'} value={password} onChange={e=>setPassword(e.target.value)} required minLength={firstMode&&!legacy?14:undefined}/></label>{firstMode&&!legacy&&<label>Conferma password<input type="password" autoComplete="new-password" value={passwordAgain} onChange={e=>setPasswordAgain(e.target.value)} required minLength={14}/></label>}{error&&<div className="error" role="alert">{error}</div>}<button className="primary full" disabled={busy} aria-busy={busy}>{busy&&<span className="loading-spinner" aria-hidden="true"/>}{busy?'Accesso in corso…':legacy?'Configura gli accessi':firstMode?'Crea password ed entra':'Accedi'} <Icon name="arrow"/></button></form>{!legacy&&<button className="text-button" onClick={()=>{setFirstMode(!firstMode);setError('');setPassword('');setPasswordAgain('');setInviteCode('')}}>{firstMode?'Hai già una password? Accedi':'Primo accesso? Crea password'}</button>}<button className="text-button" onClick={()=>{setLegacy(!legacy);setFirstMode(false);setError('');setUser('');setPassword('');setInviteCode('')}}>{legacy?'Torna al login':'Configurazione iniziale amministratore'}</button></section></main>;
 const storyProfile=data.member.id==='pietro';
 const coverProfile=data.member.id==='filippo';
 const tasks=data.tasks.filter(t=>!storyProfile&&t.kind!=='MANUAL'&&(!coverProfile||t.kind==='VIDEO_THUMBNAIL'));
 const pendingTasks=tasks.filter(pending),ongoingTasks=tasks.filter(ongoing),finished=tasks.filter(t=>!pending(t)&&!ongoing(t));
 const visible=filter==='pending'?pendingTasks:filter==='ongoing'?ongoingTasks:[...pendingTasks,...ongoingTasks];
 const latest=data.reports[0];
 const attention=finished.filter(t=>t.feedback.attentionRequired).length;
 return <div className="app">
  <header className="top"><Brand/><div className="top-actions"><button title="Aggiorna" aria-label="Aggiorna" className={"icon-btn refresh-control"+(busy?" refreshing":"")} disabled={busy} onClick={()=>void load(session,profile)}><Icon name="refresh"/></button><button className="icon-btn" aria-label="Esci" title="Esci" onClick={logout}><Icon name="logout"/></button></div></header>
  <main className="page">
   {isAdmin&&<section className="profile-switch"><div className="switch-label"><Icon name="users" size={18}/><span>Vista amministratore · sola lettura</span></div><label className="sr-only" htmlFor="profile">Scegli un profilo</label><select id="profile" value={profile} disabled={busy} onChange={e=>{setSelected(null);setConfirm(null);setFilter('all');setTab('tasks');void load(session,e.target.value)}}>{members.map(m=><option key={m.id} value={m.id}>{m.name} — {m.responsibility}</option>)}</select></section>}
   <section className="greeting"><div><span className="eyebrow">{isAdmin?"Growth Hub · amministrazione":"Growth Hub · area personale"}</span><h1>{isAdmin?data.member.name:'Ciao, '+data.member.name.split(' ')[0]}</h1><p>{data.member.responsibility}</p></div><div className="avatar">{nameInitials(data.member.name)}</div></section>
   {error&&<div className="error" role="alert">{error}</div>}{busy&&<div className="loading" role="status"><span className="loading-spinner" aria-hidden="true"/>Aggiornamento in corso…</div>}
   <div className="tab-content" key={data.member.id+":"+tab} aria-busy={busy}>
   {tab==='channel'&&<><ChannelOverview rating={data.channelScore}/><InstagramRating rating={data.socialDashboard?.instagramScore}/><div className="social-navigation"><button className="report-action" onClick={()=>{setTab('comparison');window.scrollTo(0,0)}}>Confronto Reel / Shorts <Icon name="arrow"/></button><button className="report-action" onClick={()=>{setTab('suggestions');window.scrollTo(0,0)}}>Suggerimenti YouTube <Icon name="arrow"/></button></div></>}
   {tab==='publications'&&['simone','filippo'].includes(data.member.id)&&<NewPublications data={data.socialDashboard} caption={data.member.id==='simone'}/>}
   {tab==='comparison'&&<SocialComparison data={data.socialDashboard} onBack={()=>setTab('channel')}/>}
   {tab==='suggestions'&&<YouTubeSuggestions data={data.socialDashboard} onBack={()=>setTab('channel')}/>}
   {storyProfile&&tab==='tasks'&&<StoryTiming report={latest}/>}

   {!storyProfile&&!coverProfile&&tab==='tasks'&&<>
    <section className="hero-card inbox-summary"><div className="summary-title"><Icon name="clock" size={20}/><span>Da approvare</span></div><div className="hero-number"><strong>{pendingTasks.length}</strong><span>{pendingTasks.length===1?'modifica':'modifiche'}</span></div>{pendingTasks.length>0?<p className="summary-note">Le modifiche approvate vengono eseguite nel rispettivo batch programmato.</p>:<p className="summary-note">Nessuna decisione in sospeso.</p>}</section>
    <div className="quick-stats"><button onClick={()=>setFilter('ongoing')}><Icon name="clock"/><strong>{ongoingTasks.length}</strong><span>In programma</span></button><button onClick={()=>setTab('results')}><Icon name="check"/><strong>{finished.filter(t=>['COMPLETED','SUCCEEDED'].includes(state(t))).length}</strong><span>Completate</span></button><button onClick={()=>setTab('results')}><Icon name="warning"/><strong>{attention}</strong><span>Da verificare</span></button></div>
    <div className="section-title"><h2>Proposte</h2><small>{visible.length}</small></div><div className="chips">{([{id:'all',label:'Tutte'},{id:'pending',label:'Da approvare'},{id:'ongoing',label:'In programma'}] as const).map(f=><button key={f.id} aria-pressed={filter===f.id} className={filter===f.id?'active':''} onClick={()=>setFilter(f.id)}>{f.label}</button>)}</div>
    {visible.length? <div className="task-grid">{visible.map(t=><TaskCard key={t.id} t={t} onOpen={()=>{setSelected(t);setConfirm(null)}}/>)}</div>:<Empty icon="check" title="Nessuna modifica da approvare" message={latest?'Non ci sono modifiche automatiche in questa sezione.':'Il primo report sarà disponibile dopo l’esecuzione settimanale.'}/>}
   </>}
   {coverProfile&&tab==='tasks'&&<CoverStudio pendingTasks={pendingTasks} ongoingTasks={ongoingTasks} onOpen={task=>{setSelected(task);setConfirm(null)}}/>}
   {!storyProfile&&tab==='reports'&&(detail?.overview!==data
    ? <p role="status">Caricamento dei report…</p>
    : detail.failed ? <div role="alert" className="notice">Report non disponibili. <button onClick={()=>void load(session,profile)}>Riprova</button></div>
    : <><div className="section-title"><h2>Responso delle modifiche</h2></div><p className="muted">Solo interventi realmente applicati. Primo confronto dopo 7 giorni di dati; aggiornamenti ogni due giorni.</p>{tasks.some(t=>t.status==='APPLIED')?<div className="outcome-list">{tasks.filter(t=>t.status==='APPLIED').sort((a,b)=>Date.parse(b.completedAt||'')-Date.parse(a.completedAt||'')).map(t=><OutcomeReport key={t.id} task={t} report={detail.reports.find(r=>r.weekId===t.weekId)} onOpen={()=>{setSelected(t);setConfirm(null)}}/>)}</div>:<Empty icon="chart" title="Nessun intervento da valutare" message="Il report nasce dopo l’applicazione effettiva di una modifica. Le proposte non approvate o ancora in programma non generano risultati."/>}{coverProfile&&<CoverAdvisor report={detail.reports.find(r=>!!r.evidence?.thumbnailCandidates)||latest}/>}</>)}
   {!storyProfile&&tab==='results'&&<><div className="section-title"><h2>{coverProfile?'Esiti delle copertine':'Risultati'}</h2><small>{finished.length}</small></div><p className="muted">Esiti operativi del batch: qui trovi le modifiche applicate e quelle non riuscite. Per capire se hanno funzionato, apri Report.</p>{finished.length?<div className="task-grid">{finished.map(t=><ResultCard key={t.id} task={t} onOpen={()=>{setSelected(t);setConfirm(null)}}/>)}</div>:<Empty icon="check" title="Nessun esito ancora" message="Dopo l’esecuzione, vedrai qui ogni risultato con la relativa spiegazione."/>}</>}
   {tab==='settings'&&isAdmin&&config&&<><div className="section-title"><h2>Amministrazione</h2></div><AutomationStatus status={config} busy={busy} onResume={resumeAutomation}/>{config.performance&&<StudioPerformance stats={config.performance}/>}<AutomationTests session={session} status={config} setRun={updateTest}/><section className="panel schedule-panel"><div className="panel-heading"><Icon name="settings"/><h3>Pianificazione</h3></div><p className="muted">Orari italiani. Le nuove impostazioni valgono dalle prossime settimane; le proposte già pianificate conservano le scadenze originali. Le automazioni ChatGPT esterne non vengono riprogrammate da questo pannello.</p>{config.dryRun&&<div className="notice"><Icon name="warning" size={18}/> Modalità simulazione attiva: nessuna nuova modifica su YouTube.</div>}<form onSubmit={saveSchedule}><div className="schedule-group"><h4>Report settimanale</h4><p>Apertura della settimana e raccolta dei dati.</p><div className="two"><label>Giorno<select value={config.schedule.day} onChange={e=>setConfig({...config,schedule:{...config.schedule,day:Number(e.target.value)}})}>{['Lunedì','Martedì','Mercoledì','Giovedì','Venerdì','Sabato','Domenica'].map((day,i)=><option value={i+1} key={day}>{day}</option>)}</select></label><label>Ora<input type="time" required value={config.schedule.reportTime.slice(0,5)} onChange={e=>setConfig({...config,schedule:{...config.schedule,reportTime:e.target.value}})}/></label></div></div><div className="schedule-group"><h4>Esecuzione editoriale</h4><p>Pubblicazione delle modifiche approvate.</p><div className="two"><label>Giorno<select value={config.schedule.executionDay} onChange={e=>setConfig({...config,schedule:{...config.schedule,executionDay:Number(e.target.value)}})}>{['Lunedì','Martedì','Mercoledì','Giovedì','Venerdì','Sabato','Domenica'].map((day,i)=><option value={i+1} key={day}>{day}</option>)}</select></label><label>Ora<input type="time" required value={config.schedule.executionTime.slice(0,5)} onChange={e=>setConfig({...config,schedule:{...config.schedule,executionTime:e.target.value}})}/></label></div></div><div className="schedule-group"><h4>Scadenza editoriale</h4><p>Chiusura delle proposte non approvate.</p><div className="two"><label>Giorno<select value={config.schedule.editorialExpiryDay} onChange={e=>setConfig({...config,schedule:{...config.schedule,editorialExpiryDay:Number(e.target.value)}})}>{['Lunedì','Martedì','Mercoledì','Giovedì','Venerdì','Sabato','Domenica'].map((day,i)=><option value={i+1} key={day}>{day}</option>)}</select></label><label>Ora<input type="time" required value={config.schedule.editorialExpiryTime.slice(0,5)} onChange={e=>setConfig({...config,schedule:{...config.schedule,editorialExpiryTime:e.target.value}})}/></label></div></div><div className="schedule-group"><h4>Pubblicazione copertine</h4><p>Batch indipendente dedicato a Filippo.</p><div className="two"><label>Giorno<select value={config.schedule.thumbnailDay} onChange={e=>setConfig({...config,schedule:{...config.schedule,thumbnailDay:Number(e.target.value)}})}>{['Lunedì','Martedì','Mercoledì','Giovedì','Venerdì','Sabato','Domenica'].map((day,i)=><option value={i+1} key={day}>{day}</option>)}</select></label><label>Ora<input type="time" required value={config.schedule.thumbnailTime.slice(0,5)} onChange={e=>setConfig({...config,schedule:{...config.schedule,thumbnailTime:e.target.value}})}/></label></div></div><div className="schedule-group"><h4>Scadenza copertine</h4><p>Eliminazione delle proposte grafiche scadute.</p><div className="two"><label>Giorno<select value={config.schedule.thumbnailExpiryDay} onChange={e=>setConfig({...config,schedule:{...config.schedule,thumbnailExpiryDay:Number(e.target.value)}})}>{['Lunedì','Martedì','Mercoledì','Giovedì','Venerdì','Sabato','Domenica'].map((day,i)=><option value={i+1} key={day}>{day}</option>)}</select></label><label>Ora<input type="time" required value={config.schedule.thumbnailExpiryTime.slice(0,5)} onChange={e=>setConfig({...config,schedule:{...config.schedule,thumbnailExpiryTime:e.target.value}})}/></label></div></div><label className="toggle"><div><strong>Automazione settimanale</strong><span>{config.automationHealth.some(job=>job.blockedAt)?'Bloccata dopo errori':config.schedule.enabled?'Attiva':'In pausa'}</span></div><input type="checkbox" checked={config.schedule.enabled} onChange={e=>setConfig({...config,schedule:{...config.schedule,enabled:e.target.checked}})}/></label><button className="primary full" disabled={busy}>Salva impostazioni</button></form></section><section className="panel"><div className="panel-heading"><Icon name="users"/><h3>Accessi del team</h3></div><p className="muted">Genera un invito personale per ogni account non configurato. La persona sceglierà la propria password al primo accesso.</p>{accounts.filter(a=>a.username!=='admin'||session.legacy).map(a=><div key={a.username} className="member-row"><div className="small-avatar">{nameInitials(members.find(m=>m.id===a.memberId)?.name||'Admin')}</div><div className="member-info"><strong>{members.find(m=>m.id===a.memberId)?.name||'Amministratore'}</strong><small>{a.username} · {a.configured?(a.mustChangePassword?'Primo accesso da completare':'Accesso configurato'):'Da configurare'}</small><div className="member-actions">{!a.configured?<button disabled={busy} onClick={()=>void createInvite(a)}>Genera invito</button>:<button disabled={busy} onClick={()=>{setResetting(a);setResetValue('')}}>Reimposta password</button>}{a.configured&&a.username!=='admin'&&<button disabled={busy} onClick={()=>void revoke(a)}>Disattiva</button>}</div></div></div>)}{issuedInvite&&<div className="code-box"><strong>Invito per {issuedInvite.username}</strong><p className="muted">Valido fino al {formatDate(issuedInvite.expiresAt)}. Invia il link privatamente.</p><button className="primary full" onClick={()=>{const url=location.origin+'/hub/index.html#'+new URLSearchParams({user:issuedInvite.username,invite:issuedInvite.code}).toString();void navigator.clipboard.writeText(url).then(()=>notify('Link copiato.')).catch(()=>notify('Copia il codice manualmente.'))}}> <Icon name="copy"/> Copia link di invito</button><code>{issuedInvite.code}</code><button className="text-button" onClick={()=>setIssuedInvite(null)}>Chiudi invito</button></div>}{resetting&&<form className="code-box" onSubmit={provision}><strong>Password per {resetting.username}</strong><label>Password temporanea<input type="password" autoComplete="new-password" minLength={12} value={resetValue} onChange={e=>setResetValue(e.target.value)} required/></label><button className="primary full" disabled={busy}>Salva password</button><button className="text-button" type="button" onClick={()=>{setResetting(null);setResetValue('')}}>Annulla</button></form>}</section></>}
   </div>
   
  </main>
  <HubNavigation tab={tab} pendingCount={pendingTasks.length} attention={attention}
   story={storyProfile} cover={coverProfile} publications={['simone','filippo'].includes(data.member.id)}
   admin={isAdmin} blocked={!!config?.automationHealth.some(job=>job.blockedAt)}
   onChange={next=>{setTab(next);window.scrollTo({top:0,behavior:'auto'});setSelected(null);setConfirm(null);setError('')}}/>
  {selected&&<div className="overlay" onClick={()=>{if(!busy){setSelected(null);setConfirm(null)}}}>
   <section role="dialog" aria-modal="true" aria-labelledby="task-dialog-title" tabIndex={-1}
    className={'sheet task-sheet'+(selected.kind==='VIDEO_THUMBNAIL'?' cover-sheet':'')} onClick={e=>e.stopPropagation()}>
    <div className="sheet-body">
     <header className="sheet-top"><span className="eyebrow">{kindLabel(selected)}</span>
      <button aria-label="Chiudi dettaglio" className="icon-btn" disabled={busy}
       onClick={()=>{setSelected(null);setConfirm(null)}}><Icon name="close"/></button>
     </header>
     <h2 id="task-dialog-title">{selected.title}</h2>
     <span className={'pill '+tone(selected)}>{selected.status==='PENDING'&&expired(selected)?'Scaduta':selected.feedback.label}</span>
     {selected.kind==='VIDEO_THUMBNAIL'&&session.mode==='member'&&
      <ThumbnailChoices task={selected} session={session} choice={coverChoice} onChoice={setCoverChoice} disabled={busy||!!confirm}/>}
     <div className="task-diff">
      {selected.kind!=='VIDEO_THUMBNAIL'&&selected.beforeText!==null&&
       <div className="comparison">
        <small>{['COMMENT_REPLY','IG_COMMENT_REPLY','IG_COMMENT_HIDE'].includes(selected.kind)?'Commento originale':selected.kind==='VIDEO_TITLE'?'Titolo attuale':selected.kind==='VIDEO_DESCRIPTION'?'Descrizione attuale':'Situazione attuale'}</small>
        <p className="preserve">{selected.beforeText}</p>
       </div>}
      {selected.kind!=='VIDEO_THUMBNAIL'&&selected.afterText!==null&&
       <div className="comparison proposed">
        <small>{['COMMENT_REPLY','IG_COMMENT_REPLY'].includes(selected.kind)?'Risposta da pubblicare':selected.kind==='VIDEO_TITLE'?'Nuovo titolo':selected.kind==='VIDEO_DESCRIPTION'?'Nuova descrizione':'Modifica proposta'}</small>
        <p className="preserve">{selected.afterText}</p>
       </div>}
     </div>
     <h3>Perché questa modifica</h3><p className="preserve">{selected.reason}</p>
     {!pending(selected)&&<div className="feedback"><Icon name={selected.feedback.attentionRequired?'warning':'check'}/>
      <div><strong>{selected.feedback.label}</strong><p>{selected.feedback.message}</p></div></div>}
     <div className="dates">
      <div><span>Proposta</span><strong>{formatDate(selected.createdAt)}</strong></div>
      <div><span>Scadenza decisione</span><strong>{formatDate(selected.expiresAt)}</strong></div>
      {selected.executionDueAt&&<div><span>{selected.executionRetryAt?'Nuovo tentativo':'Esecuzione prevista'}</span><strong>{formatDate(selected.executionRetryAt||selected.executionDueAt)}</strong></div>}
      {selected.completedAt&&<div><span>Esito registrato</span><strong>{formatDate(selected.completedAt)}</strong></div>}
     </div>
     {selected.kind!=='COMMENT_REPLY'&&/^[A-Za-z0-9_-]{11}$/.test(selected.targetId)&&
      <a className="secondary full" href={'https://www.youtube.com/watch?v='+encodeURIComponent(selected.targetId)}
       target="_blank" rel="noreferrer">Apri il video <Icon name="arrow"/></a>}
    </div>
    <footer className="sheet-footer">
     {isAdmin?<div className="notice">Solo il responsabile può approvare o scartare.</div>:confirm?
      <div className="confirmation">
       <strong>{confirm==='REJECTED'?'Scartare questa proposta?':confirm==='DONE'?'Confermi il completamento?':selected.kind==='VIDEO_THUMBNAIL'?'Approvi la copertina '+coverChoice+'?':'Approvi questa modifica?'}</strong>
       <p>{confirm==='REJECTED'?'La proposta verrà rimossa dalla coda.':selected.kind==='MANUAL'?'L’attività rimane manuale.':selected.kind==='VIDEO_THUMBNAIL'?'La variante scelta sarà caricata nel batch dedicato alle copertine. Le altre immagini vengono eliminate alla conferma; quella scelta dopo il caricamento riuscito.':'La modifica approvata verrà inviata nel prossimo batch attivo.'}</p>
       <div className="two"><button className="secondary" disabled={busy} onClick={()=>setConfirm(null)}>Annulla</button>
        <button className={confirm==='REJECTED'?'danger':'primary'} disabled={busy} onClick={()=>void decide()}>{busy?'Attendi…':'Conferma'}</button></div>
      </div>:pending(selected)?<div className="two">
       <button className="secondary" onClick={()=>setConfirm('REJECTED')}>Scarta</button>
       <button className="primary" disabled={selected.kind==='VIDEO_THUMBNAIL'&&!coverChoice} onClick={()=>setConfirm('APPROVED')}>
        <Icon name="check" size={17}/>{selected.kind==='VIDEO_THUMBNAIL'?'Approva '+(coverChoice||'alternativa'):'Approva'}
       </button>
      </div>:selected.status==='APPROVED'&&selected.kind==='MANUAL'&&!expired(selected)?<div className="two">
       <button className="secondary" onClick={()=>setConfirm('REJECTED')}>Scarta</button>
       <button className="primary" onClick={()=>setConfirm('DONE')}>Completata</button>
      </div>:selected.status==='APPROVED'&&selected.executionDueAt&&Date.parse(selected.executionDueAt)>Date.now()?
       <button className="secondary full" onClick={()=>setConfirm('REJECTED')}>Revoca e scarta</button>:null}
     {error&&<div className="error" role="alert">{error}</div>}
    </footer>
   </section>
  </div>}
  {toast&&<div className="toast" role="status"><Icon name="check"/>{toast}</div>}
 </div>
}
function HubNavigation({tab,pendingCount,attention,story,cover,publications,admin,blocked,onChange}:{
 tab:Tab;pendingCount:number;attention:number;story:boolean;cover:boolean;publications:boolean;
 admin:boolean;blocked:boolean;onChange:(tab:Tab)=>void;
}){
 const [expanded,setExpanded]=useState(false);
 const more=useRef<HTMLButtonElement>(null);
 useEffect(()=>{
  if(!expanded)return;
  const close=(event:KeyboardEvent)=>{if(event.key==='Escape'){setExpanded(false);more.current?.focus()}};
  document.addEventListener('keydown',close);
  return ()=>document.removeEventListener('keydown',close);
 },[expanded]);
 const tabs:{id:Tab;icon:string;label:string;primary?:boolean}[]=[
  {id:'tasks',icon:story?'clock':cover?'film':'home',label:story?'Storie':cover?'Copertine':'Proposte',primary:true},
  ...(!story?[{id:'results' as const,icon:'check',label:'Esiti',primary:true},{id:'reports' as const,icon:'chart',label:'Report'}]:[]),
  ...(publications?[{id:'publications' as const,icon:'film',label:'Nuove uscite'}]:[]),
  {id:'channel',icon:'channel',label:'Canale',primary:true},
  ...(admin?[{id:'settings' as const,icon:'settings',label:'Admin'}]:[])
 ];
 const secondary=tabs.filter(item=>!item.primary);
 const active=(id:Tab)=>tab===id||id==='channel'&&['comparison','suggestions'].includes(tab);
 const choose=(id:Tab)=>{setExpanded(false);onChange(id)};
 const indicator=(id:Tab)=>id==='settings'&&blocked||id==='results'&&attention>0;
 return <>
  {expanded&&<button className="nav-scrim" type="button" aria-label="Chiudi altre sezioni"
   tabIndex={-1} onClick={()=>{setExpanded(false);more.current?.focus()}}/>}
  <nav className="bottom hub-dock" aria-label="Navigazione principale">
   {tabs.map(item=><button key={item.id} type="button" aria-current={active(item.id)?'page':undefined}
    className={(active(item.id)?'active ':'')+(!item.primary?'dock-secondary':'')}
    onClick={()=>choose(item.id)}>
    <Icon name={item.icon}/><span>{item.label}</span>{indicator(item.id)&&<b className="dot"/>}
    {item.id==='tasks'&&pendingCount>0&&<b className="dock-count" aria-label={pendingCount+' da approvare'}>{pendingCount}</b>}
   </button>)}
   {secondary.length>0&&<button ref={more} className={'dock-more '+(expanded||secondary.some(item=>active(item.id))?'active':'')}
    type="button" aria-expanded={expanded} aria-controls={expanded?'hub-more':undefined} onClick={()=>setExpanded(!expanded)}>
    <Icon name="menu"/><span>Altro</span>{blocked&&<b className="dot"/>}
   </button>}
  </nav>
  {expanded&&<nav id="hub-more" className="hub-more" aria-label="Altre sezioni">
   {secondary.map(item=><button key={item.id} type="button" className={active(item.id)?'active':''}
    aria-current={active(item.id)?'page':undefined} onClick={()=>choose(item.id)}>
    <Icon name={item.icon}/><span>{item.label}</span>{indicator(item.id)?<b className="dot"/>:<Icon name="arrow" size={17}/>}
   </button>)}
  </nav>}
 </>;
}
function TaskCard({t,onOpen}:{t:Task;onOpen:()=>void}){return <button className={'task-card'+(pending(t)?' task-pending':'')+(isRelaunch(t)?' task-relaunch':'')} onClick={onOpen}><div className="task-top"><div className="task-icon"><Icon name={isRelaunch(t)?'link':t.kind==='MANUAL'?'spark':['COMMENT_REPLY','IG_COMMENT_REPLY','IG_COMMENT_HIDE'].includes(t.kind)?'users':'film'}/></div><div className="task-content"><span className="task-kind">{kindLabel(t)}</span><h3>{t.title}</h3></div><Icon name="arrow" size={19}/></div>{t.kind==='VIDEO_TITLE'&&t.afterText?<div className="title-preview"><small>TITOLO ATTUALE</small><p>{t.beforeText}</p><small>NUOVO TITOLO</small><p>{t.afterText}</p></div>:<p className="line-clamp">{t.reason}</p>}<div className="task-bottom"><span className={'pill '+tone(t)}>{t.status==='PENDING'&&expired(t)?'Scaduta':t.feedback.label}</span>{pending(t)?<span className={dayCount(t)<=2?'deadline urgent':'deadline'}><Icon name="clock" size={15}/>{dayCount(t)} g</span>:t.executionDueAt&&t.status==='APPROVED'?<span className="deadline"><Icon name="clock" size={15}/>{formats.dayMonth.format(new Date(t.executionDueAt))}</span>:null}</div>{t.feedback.attentionRequired&&<div className="result-note">{t.feedback.message}</div>}</button>}
function Empty({icon,title,message}:{icon:string;title:string;message:string}){return <div className="empty"><div className="empty-icon"><Icon name={icon} size={29}/></div><h3>{title}</h3><p>{message}</p></div>}
type StorySlot={kind:string;time:string;samples:number;medianReach:number|null;confidence:string;basis:string};
type StoryDay={date:string;weekday:string;slots:StorySlot[];note:string};
type Timing={status?:string;sampleCount?:number;days?:StoryDay[];note?:string;explorationHours?:string[]};
type CoverRow={videoId?:string;title?:string;video?:{videoId?:string;title?:string};firstWeekImpressions?:number|null;firstWeekCtr?:number|null;benchmarkCtrMedian?:number|null;peerCount?:number;recommendation?:string;reason?:string;recommendationType?:string;recentViews?:number|null;previousViews?:number|null;impressions?:number|null;ctr?:number|null;ctrAvailability?:string;from?:string;to?:string;previousFrom?:string;previousTo?:string;avgViewPercentage?:number|null;watchMinutes?:number|null;visualStatus?:string;confidence?:string;visualAnalysis?:string;issues?:{aspect:string;observation:string;impact:string}[];brief?:{headlineWhite?:string;headlineGold?:string;subject?:string;composition?:string;background?:string;remove?:string;preserve?:string};testPlan?:string;blockingReason?:string};
type CoverEvidence={status?:string;candidates?:CoverRow[];observations?:CoverRow[];groups?:{cohort:string;items:CoverRow[]}[];auditCoverage?:number;shortlisted?:number;note?:string;from?:string;to?:string;updatedAt?:string};
function CoverStudio({pendingTasks,ongoingTasks,onOpen}:{pendingTasks:Task[];ongoingTasks:Task[];onOpen:(task:Task)=>void}){
 function CoverQueue({title,tasks}:{title:string;tasks:Task[]}){
  if(!tasks.length)return null;
  return <section><div className="section-title"><h2>{title}</h2><small>{tasks.length}</small></div>
   <div className="cover-queue">{tasks.map(task=><button type="button" className="cover-queue-card" key={task.id} onClick={()=>onOpen(task)}>
    <img src={'https://i.ytimg.com/vi/'+encodeURIComponent(task.targetId)+'/hqdefault.jpg'} alt="" loading="lazy"/>
    <div><h3>{task.title.replace(/^Copertina:\s*/,'')}</h3>
     <p>{pending(task)?pendingThumbnailLetters(task.afterText).length+' '+(pendingThumbnailLetters(task.afterText).length===1?'variante':'varianti')+' da confrontare':task.feedback.label}</p>
    </div><Icon name="arrow" size={18}/>
   </button>)}</div>
  </section>;
 }
 return <section className="cover-studio">
  <div className="cover-studio-header">
   <div><Icon name="film" size={23}/><h2>Studio copertine</h2><p>Fino a 5 video e 15 varianti a settimana. Scegli una copertina per video entro il batch dedicato; consulta le scadenze di ogni proposta.</p></div>
   <div className="cover-studio-count"><strong>{pendingTasks.length}</strong><span>Da approvare</span></div>
  </div>
  <CoverQueue title="Da approvare" tasks={pendingTasks}/>
  <CoverQueue title="In programma" tasks={ongoingTasks}/>
  {!pendingTasks.length&&!ongoingTasks.length&&<Empty icon="film" title="Nessuna copertina in coda" message="Le proposte con le immagini compariranno qui dopo la prossima raccolta."/>}
 </section>;
}
function pendingThumbnailLetters(afterText:string|null):string[]{
 try{
  const hashes=JSON.parse(afterText??'null');
  if(Array.isArray(hashes)&&hashes.length===1)return ['C'];
  if(hashes&&!Array.isArray(hashes)&&typeof hashes==='object')
   return ['A','B','C'].filter(letter=>typeof hashes[letter]==='string'&&hashes[letter].length>0);
 }catch{/* Existing previews use three alternatives by default. */}
 return ['A','B','C'];
}
function ThumbnailChoices({task,session,choice,onChoice,disabled}:{task:Task;session:Session;choice:string|null;onChoice:(v:string)=>void;disabled:boolean}){
 const [images,setImages]=useState<Record<string,string>>({}),[error,setError]=useState(false),[loading,setLoading]=useState(true);
 const letters=task.status==='PENDING'?pendingThumbnailLetters(task.afterText):task.sourceChoice&&['APPROVED','EXECUTING','UNKNOWN','FAILED','DRY_RUN','STALE'].includes(task.status)?[task.sourceChoice]:[];
 const letterKey=letters.join('');
 const ready=!!letters.length&&letters.every(letter=>!!images[letter]);
 const featured=task.sourceChoice||choice||letters[0];
 useEffect(()=>{
  let active=true;const urls:string[]=[];const abort=new AbortController();
  setImages({});setError(false);setLoading(!!letterKey);
  async function load(){
   try{
    const result:Record<string,string>={};
    for(const letter of letterKey){
     const response=await fetch('/growth-hub/tasks/'+encodeURIComponent(task.id)+'/thumbnail/'+letter,{headers:{'X-Growth-Token':session.header},cache:'no-store',credentials:'omit',signal:abort.signal});
     if(!response.ok||!response.headers.get('content-type')?.includes('image/jpeg'))throw Error('Copertina non disponibile');
     const url=URL.createObjectURL(await response.blob());
     if(!active){URL.revokeObjectURL(url);return}urls.push(url);result[letter]=url;
    }
    if(active)setImages(result);
   }catch{if(active)setError(true)}finally{if(active)setLoading(false)}
  }
  void load();return()=>{active=false;abort.abort();urls.forEach(URL.revokeObjectURL)};
 },[task.id,task.revision,session.header,letterKey]);
 return <div className="thumbnail-choice">
  <div className="cover-compare">
   <figure><figcaption>{task.status==='APPLIED'?'Copertina pubblicata':'Attuale su YouTube'}</figcaption>
    <img className="cover-preview" src={'https://i.ytimg.com/vi/'+encodeURIComponent(task.targetId)+'/hqdefault.jpg'} alt="Miniatura attuale" loading="lazy"/></figure>
   {featured&&images[featured]&&<figure className="cover-featured"><figcaption>Alternativa {featured}</figcaption>
    <img className="cover-preview" src={images[featured]} alt={'Anteprima grande dell’alternativa '+featured}/></figure>}
  </div>
  {task.status==='APPLIED'?<p>Alternativa {task.sourceChoice} pubblicata. Le immagini temporanee sono state eliminate.</p>:null}
  {loading?<p role="status" className="muted">Caricamento delle alternative…</p>:error?<p className="error">Non è stato possibile caricare le immagini. Riapri il dettaglio.</p>:null}
  {task.status==='PENDING'&&ready?<h3>{letters.length===1?'Copertina proposta':'Scegli un’alternativa'}</h3>:null}
  {task.status==='PENDING'&&<div className="thumbnail-options" role="group" aria-label="Alternative di copertina">{letters.map(letter=>images[letter]&&<button key={letter} type="button" className={'thumbnail-option '+(choice===letter?'chosen':'')} aria-pressed={choice===letter} disabled={disabled||!ready} onClick={()=>onChoice(letter)}>
   <img src={images[letter]} alt=""/><span>Alternativa {letter}{choice===letter&&<Icon name="check" size={14}/>}</span></button>)}</div>}
 </div>
}
function CoverAdvisor({report}:{report?:Report}){
 const evidence=report?.evidence?.thumbnailCandidates as CoverEvidence|undefined;
 const groups=evidence?.groups||[{cohort:'RECENT',items:[...(evidence?.candidates||[]),...(evidence?.observations||[])]}];
 const count=groups.reduce((sum,g)=>sum+g.items.filter(r=>Boolean(r.recommendation)).length,0);
 const observed=groups.reduce((sum,g)=>sum+g.items.filter(r=>r.visualStatus==='OBSERVED').length,0);
 const [filter,setFilter]=useState('ALL');
 const num=(n:number|null|undefined)=>typeof n==='number'&&Number.isFinite(n)?formats.decimal.format(n):'—';
 const ctr=(n:number|null|undefined)=>typeof n==='number'&&Number.isFinite(n)?formats.percent.format(n):'—';
 const labels:Record<string,string>={OPTIMIZE:'Da migliorare',TEST:'Test consigliato',KEEP:'Mantieni',WAIT:'Attendi',NEW_REVIEW:'Nuovo video · da valutare',RELAUNCH_REVIEW:'Possibile rilancio'};
 const titles:Record<string,string>={NEW:'Appena pubblicati',RECENT:'Video recenti',EVERGREEN:'Video storici'};
 const tones:Record<string,string>={OPTIMIZE:'warn',KEEP:'good',WAIT:'neutral',TEST:'neutral'};
 const filtered=groups.map(g=>({...g,items:g.items.filter(r=>filter==='ALL'||(filter==='ACTION'?['OPTIMIZE','TEST','RELAUNCH_REVIEW'].includes(r.recommendationType||''):filter==='WAIT'?['WAIT','KEEP','NEW_REVIEW'].includes(r.recommendationType||''):r.visualStatus==='OBSERVED'))}));
 function Cover({item:r}:{item:CoverRow}){
  const id=r.video?.videoId||r.videoId;
  const title=r.video?.title||r.title||'Video del canale';
  const valid=typeof id==='string'&&/^[A-Za-z0-9_-]{11}$/.test(id);
  const delta=typeof r.recentViews==='number'&&typeof r.previousViews==='number'&&r.previousViews>0?(r.recentViews/r.previousViews-1)*100:null;
  const gap=r.ctr!=null&&r.benchmarkCtrMedian!=null?(r.ctr-r.benchmarkCtrMedian)*100:null;
  const b=r.brief;
  const briefRows=[['Soggetto',b?.subject],['Composizione',b?.composition],['Sfondo e contrasto',b?.background],['Da eliminare',b?.remove],['Da conservare',b?.preserve]];
  return <article className="panel cover-card cover-diagnostic">
  {valid&&<figure className="cover-current"><img className="cover-preview" src={'https://i.ytimg.com/vi/'+id+'/hqdefault.jpg'} alt={'Miniatura YouTube: '+title} loading="lazy"/><figcaption>Miniatura attuale su YouTube · può cambiare dopo l’analisi</figcaption></figure>}
  <div className="cover-heading"><h3>{title}</h3><span className={'pill '+(tones[r.recommendationType||'']||'neutral')}>{labels[r.recommendationType||'']||'Da valutare'}</span></div>
  <div className="cover-evidence-line"><span>{r.visualStatus==='OBSERVED'?'Miniatura esaminata':'Analisi visiva non verificata'}</span>{r.confidence&&<span>Confidenza: {({HIGH:'alta',MEDIUM:'media',LOW:'bassa'} as Record<string,string>)[r.confidence]||'non definita'}</span>}</div>
  {r.from&&r.to&&<small>Periodo: {shortDate(r.from)} – {shortDate(r.to)}{r.previousFrom&&r.previousTo?' · confronto '+shortDate(r.previousFrom)+' – '+shortDate(r.previousTo):''}</small>}
  <div className="cover-metrics"><div><small>Visualizzazioni</small><strong>{num(r.recentViews)}</strong><small>{delta===null?'Confronto assente':(delta>0?'+':'')+fmt(delta)+'% vs periodo precedente'}</small></div><div><small>Impressioni</small><strong>{num(r.impressions)}</strong><small>{r.impressions==null?'Non disponibili':'Periodo analizzato'}</small></div><div><small>CTR recente</small><strong>{ctr(r.ctr)}</strong><small>{gap===null?'Benchmark assente':(gap>0?'+':'')+fmt(gap)+' p.p. vs mediana'}</small></div><div><small>Visione media</small><strong>{r.avgViewPercentage==null?'—':num(r.avgViewPercentage)+'%'}</strong><small>Retention media</small></div><div><small>Tempo di visione</small><strong>{r.watchMinutes==null?'—':num(r.watchMinutes/60)+' h'}</strong><small>Periodo analizzato</small></div><div><small>CTR comparabile</small><strong>{ctr(r.benchmarkCtrMedian)}</strong><small>{r.peerCount?num(r.peerCount)+' video comparabili':'Campione assente'}</small></div></div>
  {r.firstWeekImpressions!=null&&<small>Prima settimana (storico): {num(r.firstWeekImpressions)} impressioni · CTR {ctr(r.firstWeekCtr)}</small>}
  <section className="cover-block"><h4>Perché intervenire</h4><p>{r.reason||'Dati insufficienti per una diagnosi.'}</p>{r.blockingReason&&<p className="cover-hold">{r.blockingReason}</p>}</section>
  <section className="cover-block"><h4>Analisi della grafica</h4><p>{r.visualAnalysis||(r.visualStatus==='OBSERVED'?'Osservazione registrata.':'Non è stata verificata la miniatura effettiva: nessun difetto visivo attribuito.')}</p>{r.visualStatus==='OBSERVED'&&Array.isArray(r.issues)&&r.issues.map((issue,i)=><div className="cover-issue" key={i}><strong>{issue.aspect}</strong><p>{issue.observation}</p><small>Possibile effetto: {issue.impact}</small></div>)}</section>
  {r.recommendation&&<section className="cover-block cover-recommendation"><h4>Indicazioni per Filippo</h4><p>{r.recommendation}</p>{b&&(b.headlineWhite||b.headlineGold)&&<div className="cover-headline"><small>Testo grafico suggerito</small><strong>{b.headlineWhite}</strong><strong className="cover-gold">{b.headlineGold}</strong></div>}{briefRows.filter(([,v])=>!!v).map(([label,v])=><div className="cover-brief-row" key={label}><small>{label}</small><p>{v}</p></div>)}</section>}
  {r.testPlan&&<section className="cover-block"><h4>Come verificare il miglioramento</h4><p>{r.testPlan}</p></section>}
  {valid&&<a className="cover-video-link" href={'https://www.youtube.com/watch?v='+id} target="_blank" rel="noopener noreferrer">Apri il video <Icon name="arrow" size={18}/></a>}</article>
 }
 return <section className="cover-advisor"><div className="hero-card"><h2>Analisi copertine</h2><p className="muted">Metriche e osservazioni sulle miniature del catalogo.</p><div className="hero-caption"><span>{count} consigli</span><span>{typeof evidence?.auditCoverage==='number'?evidence.auditCoverage+' video esaminati':'Dati parziali'}</span><span>{observed} miniature osservate</span></div>{evidence?.updatedAt&&<small>Ultima analisi: {formatDate(evidence.updatedAt)}</small>}</div>
 {evidence?.note&&<div className="notice"><Icon name="chart" size={18}/><span>{evidence.note}</span></div>}
 <div className="chips cover-filters" aria-label="Filtra consigli">{[['ALL','Tutti'],['ACTION','Da valutare'],['WAIT','Mantieni / attendi'],['OBSERVED','Viste']].map(([value,label])=><button key={value} aria-pressed={filter===value} className={filter===value?'active':''} onClick={()=>setFilter(value)}>{label}</button>)}</div>
 {filtered.filter(g=>g.items.length>0).map(g=><section key={g.cohort}><div className="section-title"><h2>{titles[g.cohort]||'Video'}</h2><small>{g.items.length}</small></div><div className="cover-list">{g.items.map((r,i)=><Cover key={r.video?.videoId||r.videoId||i} item={r}/>)}</div></section>)}
 {!filtered.some(g=>g.items.length>0)&&<Empty icon="film" title={count?'Nessun consiglio in questa categoria':'In attesa della prossima analisi'} message={count?'Cambia filtro per consultare le altre indicazioni.':'Le idee compariranno dopo la raccolta del venerdì.'}/>}
 <div className="notice"><Icon name="chart" size={18}/><span>CTR basso e calo delle visualizzazioni non dimostrano da soli che la copertina sia la causa. Nessuna immagine viene generata, approvata o pubblicata da questa sezione.</span></div></section>
}
function StoryTiming({report}:{report?:Report}){
 const timing=report?.evidence?.storyTiming as Timing|undefined;
 const fmtDay=(date:string)=>formats.storyDate.format(new Date(date+'T12:00:00+01:00'));
 return <section className="story-timing"><div className="hero-card"><h2>Orari delle storie</h2><p className="muted">Instagram · ora italiana</p><div className="hero-caption"><span>{timing?.sampleCount===undefined?'Campione non disponibile':timing.sampleCount+' osservazioni storiche'}</span><span>Ultimi 120 giorni</span></div></div>
 <div className="notice"><Icon name="chart" size={18}/><span>{timing?.note||'Non ci sono ancora dati confrontabili. Gli orari di prova non indicano quando i follower sono online.'}</span></div>
 {timing?.days?.length?<><div className="section-title"><h2>Prossimi 7 giorni</h2></div><div className="story-days">{timing.days.map(day=><article className="panel story-day" key={day.date}><h3>{fmtDay(day.date)}</h3>{day.slots.length?day.slots.map(slot=><div className="story-slot" key={slot.kind}><div><strong className="story-hour">{slot.time}</strong><small>{slot.kind==='ANSWER'?'Storia risposta':'Storia interattiva'}</small></div><div className="story-evidence"><span className={'pill '+(slot.confidence==='EXPLORATION'?'neutral':'good')}>{slot.confidence==='EXPLORATION'?'Da sperimentare':'Dati osservati'}</span><small>{slot.samples} storie · {slot.medianReach==null?'Copertura non disponibile':Math.round(slot.medianReach)+' account raggiunti (mediana)'}</small><small>{slot.basis==='SAME_WEEKDAY'?'Confronto stesso giorno':slot.basis==='ALL_DAYS'?'Confronto su tutti i giorni':'Campione insufficiente'}</small></div></div>):<p className="muted">{day.note}</p>}</article>)}</div></>:<div className="panel"><h3>Fasce da sperimentare</h3><div className="story-slot"><strong className="story-hour">09:00</strong><small>Mattina</small></div><div className="story-slot"><strong className="story-hour">16:00</strong><small>Pomeriggio</small></div><p>Non sono i migliori orari dimostrati. Verifica le uscite YouTube prima di pubblicare: il calendario non è ancora verificato per questo report.</p></div>}
 </section>
}
type Comparison={status?:string;summary?:string;days?:number|null;beforeViews?:number|null;afterViews?:number|null;beforeWatchMinutes?:number|null;afterWatchMinutes?:number|null;beforeCtr?:number|null;afterCtr?:number|null;beforeRevenueUSD?:number|null;afterRevenueUSD?:number|null;beforeFrom?:string;beforeTo?:string;afterFrom?:string;afterTo?:string;updatedAt?:string};
type ResultUpdate=Comparison&{appliedAt?:string;firstReport?:Comparison;fourteenDayReport?:Comparison;latest?:Comparison;commentVerified?:boolean};
const obj=(v:unknown):Record<string,unknown>=>v&&typeof v==='object'&&!Array.isArray(v)?v as Record<string,unknown>:{};
const fmt=(v:number)=>formats.decimal.format(v);
const shortDate=(v:unknown)=>typeof v==='string'&&/^\d{4}-\d{2}-\d{2}$/.test(v)?formats.reportDate.format(new Date(v+'T12:00:00Z')):'';
type SocialMetric={views?:number|null;reach?:number|null;likes?:number|null;comments?:number|null;shares?:number|null;saves?:number|null;averageWatchSeconds?:number|null;watchMinutes?:number|null;subscribersGained?:number|null};
type SocialPublication=SocialMetric&{mediaId:string;title?:string;caption?:string;permalink?:string;publishedAt?:string;observedAt?:string;analysis?:string;graphicAdvice?:string};
type SocialPair={title:string;youtubeId:string;instagramId:string;instagramPermalink?:string;evidence:string;window:string;instagram:SocialMetric;youtube:SocialMetric;note?:string;observedAt?:string};
type TopicConversion={topic:string;videoCount?:number;views?:number;subscribersGained?:number;subscribersPer1000?:number;note?:string};
type EvergreenChange={title:string;videoId:string;taskId:string;memberName:string;kind:string;appliedAt:string;publishedAt?:string;days:number;beforeViews?:number|null;afterViews?:number|null;beforeCtr?:number|null;afterCtr?:number|null;summary?:string};
type InstagramScore={version?:string;status?:string;score?:number;beforeFrom?:string;beforeTo?:string;afterFrom?:string;afterTo?:string;followersNow?:number;updatedAt?:string;categories?:ChannelCategory[];method?:string};
type SocialDashboard={updatedAt?:string;note?:string;instagramScore?:InstagramScore;publications?:SocialPublication[];captionAdvice?:{mediaId:string;title:string;before:string;after:string;reason:string;permalink?:string}[];comparison?:{items:SocialPair[];note?:string};suggestions?:{topics:TopicConversion[];evergreen:EvergreenChange[];note?:string;from?:string;to?:string}};
const safeVideoLink=(id:string)=>/^[A-Za-z0-9_-]{11}$/.test(id)?'https://www.youtube.com/watch?v='+id:null;
function safeIgLink(s?:string){try{const u=new URL(s||'');return u.protocol==='https:'&&['www.instagram.com','instagram.com'].includes(u.hostname)?u.href:null}catch{return null}}
const metricText=(v?:number|null)=>typeof v==='number'&&Number.isFinite(v)?formats.decimal.format(v):'—';
function SocialMetrics({data,instagram=false}:{data:SocialMetric;instagram?:boolean}){
 const fields:[string,number|null|undefined,string?][]=[['Visualizzazioni',data.views],...(instagram?[['Copertura',data.reach],['Condivisioni',data.shares],['Salvataggi',data.saves],['Visione media',data.averageWatchSeconds,' s']] as [string,number|null|undefined,string?][]:[['Iscritti acquisiti',data.subscribersGained],['Minuti guardati',data.watchMinutes]] as [string,number|null|undefined,string?][]),['Mi piace',data.likes],['Commenti',data.comments]];
 return <div className="social-metrics">{fields.map(([name,value,suffix])=><div key={name}><small>{name}</small><strong>{metricText(value)}{value!=null?suffix||'':''}</strong></div>)}</div>
}
function InstagramRating({rating:r}:{rating?:InstagramScore}){
 return <section className="social-section"><div className="section-title"><h2>Instagram</h2><small>28 giorni</small></div>
 {!r||r.version!=='INSTAGRAM_28D_V1'?<Empty icon="chart" title="Valutazione Instagram non disponibile" message="Comparirà dopo la prima raccolta di dati Meta verificati."/>:<article className="panel"><div className="social-grade"><div><small>Voto Instagram</small><strong>{metricText(r.score)}<span>/10</span></strong></div><div><small>Follower rilevati</small><b>{metricText(r.followersNow)}</b></div></div><p className="muted">{shortDate(r.afterFrom)} – {shortDate(r.afterTo)} · confronto {shortDate(r.beforeFrom)} – {shortDate(r.beforeTo)}</p>
 {(r.categories||[]).map(c=><div className="social-score-row" key={c.key}><div><strong>{c.label}</strong><small>{metricText(c.before)} → {metricText(c.after)}</small></div><b>{c.score==null?'—':metricText(c.score)+'/10'}</b></div>)}<p className="muted">{r.method}</p></article>}
 </section>
}
function NewPublications({data,caption}:{data?:SocialDashboard;caption:boolean}){
 return <section className="social-section"><div className="section-title"><h2>Nuove pubblicazioni</h2></div><p className="muted">Reel recenti · metriche cumulative alla data di rilevazione, non finestre di uguale età. {data?.updatedAt?formatDate(data.updatedAt):''}</p>
 {data?.publications?.length?data.publications.map(r=><article className="panel social-publication" key={r.mediaId}><h3>{r.title||'Reel Instagram'}</h3><small>{formatDate(r.publishedAt)}</small><SocialMetrics data={r} instagram/>{r.analysis&&<><h4>Analisi editoriale</h4><p>{r.analysis}</p></>}{r.graphicAdvice&&<><h4>Indicazioni grafiche per Filippo</h4><p>{r.graphicAdvice}</p></>}{safeIgLink(r.permalink)&&<a className="cover-video-link" href={safeIgLink(r.permalink)!} target="_blank" rel="noopener noreferrer">Apri Reel <Icon name="arrow"/></a>}</article>):<Empty icon="film" title="Nessun Reel analizzato" message="La prossima raccolta caricherà i Reel pubblicati e le metriche restituite da Meta."/>}
 {caption&&<><div className="section-title"><h2>Caption dei Reel pubblicati</h2></div><p className="muted">Suggerimenti per Simone da applicare manualmente nell’app Instagram. Le caption della coda futura modificabili compariranno invece tra le proposte da approvare.</p>{(data?.captionAdvice||[]).map(r=><article key={r.mediaId} className="panel"><h3>{r.title}</h3><p>{r.reason}</p><div className="comparison"><small>Attuale</small><p>{r.before||'Nessuna caption'}</p></div><div className="comparison proposed"><small>Suggerita</small><p>{r.after}</p></div>{safeIgLink(r.permalink)&&<a className="cover-video-link" href={safeIgLink(r.permalink)!} target="_blank" rel="noopener noreferrer">Apri Reel <Icon name="arrow"/></a>}</article>)}</>}
 </section>
}
function SocialComparison({data,onBack}:{data?:SocialDashboard;onBack:()=>void}){
 return <section className="social-section"><button className="text-button" onClick={onBack}>‹ Torna a Canale</button><div className="section-title"><h2>Reel / Shorts</h2></div><p className="muted">Solo contenuti con corrispondenza verificata. Le piattaforme contano le visualizzazioni in modo diverso.</p>
 {data?.comparison?.items?.length?data.comparison.items.map(r=><article className="panel social-publication" key={r.youtubeId+':'+r.instagramId}><h3>{r.title}</h3><small>{r.window}</small><div className="social-compare"><div><span>Instagram</span><strong>{metricText(r.instagram.views)}</strong><small>Visualizzazioni</small></div><div><span>YouTube</span><strong>{metricText(r.youtube.views)}</strong><small>Visualizzazioni</small></div></div><p>{r.note||r.evidence}</p><details><summary>Altre metriche e corrispondenza</summary><h4>Instagram</h4><SocialMetrics data={r.instagram} instagram/><h4>YouTube</h4><SocialMetrics data={r.youtube}/><p className="muted">{r.evidence}</p></details><div className="social-links">{safeIgLink(r.instagramPermalink)&&<a href={safeIgLink(r.instagramPermalink)!} target="_blank" rel="noopener noreferrer">Instagram</a>}{safeVideoLink(r.youtubeId)&&<a href={safeVideoLink(r.youtubeId)!} target="_blank" rel="noopener noreferrer">YouTube</a>}</div></article>):<Empty icon="film" title="Nessun abbinamento verificato" message={data?.comparison?.note||'Non confrontiamo contenuti diversi solo perché i titoli sono simili. Gli abbinamenti compariranno dopo la verifica.'}/>}
 </section>
}
function YouTubeSuggestions({data,onBack}:{data?:SocialDashboard;onBack:()=>void}){
 const s=data?.suggestions;
 return <section className="social-section"><button className="text-button" onClick={onBack}>‹ Torna a Canale</button><div className="section-title"><h2>Suggerimenti YouTube</h2></div><p className="muted">{s?.note||'Dati e suggerimenti della raccolta editoriale, nessuna attribuzione causale automatica.'}</p>
 <div className="section-title"><h2>Conversione per argomento</h2></div><p className="muted">{shortDate(s?.from)} – {shortDate(s?.to)} · iscritti acquisiti ogni 1.000 visualizzazioni.</p>
 {s?.topics?.length?<article className="panel">{s.topics.map((r,i)=><div className="social-topic" key={r.topic+i}><div><strong>{r.topic}</strong><small>{metricText(r.videoCount)} video · {metricText(r.views)} views · {metricText(r.subscribersGained)} iscritti acquisiti</small>{r.note&&<p>{r.note}</p>}</div><b>{metricText(r.subscribersPer1000)}</b></div>)}</article>:<Empty icon="chart" title="Conversione in attesa dei dati" message="Servono metriche per video e argomenti distinti; nessun valore stimato."/>}
 <div className="section-title"><h2>Evergreen in ripresa</h2></div><p className="muted">Video storici con aumento osservato dopo una modifica realmente applicata. Il responsabile è quello registrato nell’intervento.</p>
 {s?.evergreen?.length?s.evergreen.map(r=><article className="panel social-publication" key={r.taskId}><h3>{r.title}</h3><div className="social-score-row"><div><strong>{r.memberName}</strong><small>{r.kind} · {formatDate(r.appliedAt)}</small></div><span>{r.days} giorni</span></div><div className="social-compare"><div><small>Prima</small><strong>{metricText(r.beforeViews)}</strong><small>Views</small></div><div><small>Dopo</small><strong>{metricText(r.afterViews)}</strong><small>Views</small></div></div>{r.summary&&<p>{r.summary}</p>}{safeVideoLink(r.videoId)&&<a className="cover-video-link" href={safeVideoLink(r.videoId)!} target="_blank" rel="noopener noreferrer">Apri video <Icon name="arrow"/></a>}</article>):<Empty icon="chart" title="Nessuna ripresa attribuibile a un intervento registrato" message="I risultati compariranno quando esistono confronti maturi, non quando una proposta è soltanto approvata."/>}
 </section>
}
type ChannelYear={from:string;to:string;views?:number|null;subscribers?:number|null;revenue?:number|null;watchMinutes?:number|null};
type ChannelAudience={start:number;end:number;average:number};
type ChannelCategory={key:string;label:string;before?:number;after?:number;change?:number;score?:number;unit?:string;totalBefore?:number;totalAfter?:number};
type ChannelRating={version?:string;updatedAt?:string;before?:ChannelYear;after?:ChannelYear;beforeAudience?:ChannelAudience;afterAudience?:ChannelAudience;currentSubscribers?:number;anchorNote?:string;audienceEstimated?:boolean;watchHoursBefore?:number|null;watchHoursAfter?:number|null;categories?:ChannelCategory[];score?:number;assessment?:string;method?:string;currency?:string};
function ChannelOverview({rating:r}:{rating?:ChannelRating}){
 if(r?.version!=='SUBSCRIBER_NORMALIZED_V2'||!r.after||!r.before)return <Empty icon="channel" title="Valutazione in aggiornamento" message="Stiamo ricalcolando le performance in proporzione agli iscritti di ciascun periodo."/>;
 const display=(n?:number|null,key?:string)=>typeof n!=='number'?'—':key==='revenue'?formats.usd.format(n):(key==='subscribers'?formats.decimal:formats.integer).format(n);
 const change=(v?:number)=>typeof v!=='number'?'Confronto non disponibile':(v>0?'+':'')+fmt(v)+'%';
 const verdict=(v?:number)=>typeof v!=='number'?'Dati insufficienti':v>=20?'Crescita positiva':v>=0?'Possiamo fare di più':'Da migliorare';
 const advice:Record<string,string>={views:'Misuriamo se il pubblico raggiunto cresce più velocemente della base degli iscritti.',subscribers:'Misuriamo quanto cresce il canale rispetto al numero di persone già iscritte.',revenue:'Misuriamo quanto rende il canale tenendo conto delle sue dimensioni.'};
 const value=(n:number|undefined,key:string)=>typeof n==='number'?display(n,key)+(key==='subscribers'?'%':''):'—';
 const rpm=(y:ChannelYear)=>typeof y.revenue==='number'&&typeof y.views==='number'&&y.views>0?y.revenue/y.views*1000:null;
 const oldRpm=rpm(r.before),newRpm=rpm(r.after);
 const efficiency=oldRpm!==null&&newRpm!==null&&oldRpm>0?(newRpm-oldRpm)/oldRpm*100:null;
 const watchChange=typeof r.watchHoursBefore==='number'&&typeof r.watchHoursAfter==='number'&&r.watchHoursBefore>0?(r.watchHoursAfter/r.watchHoursBefore-1)*100:undefined;
 return <section className="channel-overview"><div className="channel-rating"><div className="summary-title">Andamento del canale</div><div className="score-gauge" role="img" aria-label={typeof r.score==='number'?'Voto indicativo '+r.score+' su 10':'Voto non disponibile'} style={{'--score':(r.score||0)/10*100+'%'} as React.CSSProperties}><div><strong>{typeof r.score==='number'?fmt(r.score):'—'}</strong><small>su 10</small></div></div><h2>{r.assessment||'Dati insufficienti'}</h2><p className="muted">Valutazione in proporzione agli iscritti</p><p className="channel-period">{shortDate(r.after.from)} – {shortDate(r.after.to)}</p></div>
 <div className="panel channel-audience"><h3>Dimensioni del canale</h3>{typeof r.currentSubscribers==='number'&&<div className="channel-value">≈ {display(r.currentSubscribers)} <small>iscritti all’ultima rilevazione</small></div>}<div className="channel-comparison"><small>Media iscritti · periodo precedente</small><span>{r.beforeAudience?'≈ '+display(r.beforeAudience.average):'—'}</span></div><div className="channel-comparison"><small>Media iscritti · periodo recente</small><span>{r.afterAudience?'≈ '+display(r.afterAudience.average):'—'}</span></div><p>Confrontiamo il rendimento, non soltanto la crescita dei numeri.</p></div>
 <div className="channel-metrics">{(r.categories||[]).map(x=><article className="panel channel-stat" key={x.key}><div className="channel-stat-title"><h3>{x.label}</h3>{typeof x.score==='number'&&<small>{fmt(x.score)}/10</small>}</div><strong className="channel-value">{value(x.after,x.key)}</strong><small>{x.unit}</small><div className="channel-change"><span className={'pill '+(typeof x.change!=='number'?'neutral':x.change>=0?'good':'warn')}>{change(x.change)}</span><small>{verdict(x.change)}</small></div><div className="channel-comparison"><small>Rendimento precedente</small><span>{value(x.before,x.key)}</span></div><div className="channel-comparison"><small>Totali prima → dopo</small><span>{display(x.totalBefore,x.key)} → {display(x.totalAfter,x.key)}</span></div><p>{advice[x.key]}</p>{x.key==='revenue'&&efficiency!==null&&<div className="notice">Ricavi ogni 1.000 visualizzazioni: {change(efficiency)}. {efficiency<0?'Il rendimento è diminuito: possiamo monetizzare meglio il traffico.':'Il rendimento non è diminuito.'}</div>}</article>)}</div>
 <div className="panel"><h3>Tempo di visione</h3><div className="channel-value">{display(r.watchHoursAfter)}</div><small>Ore ogni 1.000 iscritti medi</small><div className="channel-comparison"><small>Periodo precedente</small><span>{display(r.watchHoursBefore)}</span></div><div className="channel-change"><span className={'pill '+(watchChange===undefined?'neutral':watchChange>=0?'good':'warn')}>{change(watchChange)}</span></div></div>
 <details className="panel channel-method"><summary>Come calcoliamo il voto</summary><p>{r.method}</p><p>{r.anchorNote}</p><p>Periodo precedente: {shortDate(r.before.from)} – {shortDate(r.before.to)}. I totali servono da contesto, non determinano il voto.</p>{r.updatedAt&&<small>Aggiornato: {formatDate(r.updatedAt)}</small>}</details></section>
}
function OutcomeReport({task:t,report,onOpen}:{task:Task;report?:Report;onOpen:()=>void}){
 const u=obj(obj(report?.evidence).resultUpdates)[t.id] as ResultUpdate|undefined;
 const applied=u?.appliedAt||t.completedAt;
 const at=applied?Date.parse(applied):NaN;
 const elapsed=Number.isFinite(at)?Math.max(0,Math.floor((Date.now()-at)/86400000)):null;
 const reviewAt=Number.isFinite(at)?new Date(at+14*86400000).toISOString():null;
 const comment=['COMMENT_REPLY','IG_COMMENT_REPLY'].includes(t.kind);
 const ig=t.kind.startsWith('IG_');
 const operational=ig||comment||t.kind.startsWith('PLAYLIST_')||t.kind==='CAPTION_ADD';
 const seven=u?.firstReport||(u?.days===7?u:undefined);
 const fourteen=u?.fourteenDayReport||(u?.days===14?u:undefined);
 const latest=u?.latest||u;
 const observed=(v?:Comparison)=>v?.status==='OBSERVED'||v?.status==='OBSERVATIONAL';
 const compare=(label:string,b:number|null|undefined,a:number|null|undefined,format:(v:number)=>string=fmt)=>{
  if(typeof b!=='number'||typeof a!=='number')return null;
  const delta=b===0?null:(a-b)/Math.abs(b)*100;
  const scale=Math.max(Math.abs(b),Math.abs(a),Number.EPSILON);
  const width=(v:number)=>Math.min(100,Math.abs(v)/scale*100)+'%';
  return <div className="outcome-metric"><small>{label}</small><div className="outcome-values"><div><small>Prima</small><strong>{format(b)}</strong></div><Icon name="arrow" size={18}/><div><small>Dopo</small><strong>{format(a)}</strong></div></div><div className="outcome-bars" aria-hidden="true"><div className="outcome-bar-track"><span className="outcome-bar before" style={{width:width(b)}}/></div><div className="outcome-bar-track"><span className={'outcome-bar '+(a>b?'improved':a<b?'declined':'unchanged')} style={{width:width(a)}}/></div></div><span className={'pill '+(a>b?'good':a<b?'warn':'neutral')}>{delta===null?(a===0?'Invariato':'Da zero a '+format(a)):(delta>0?'+':'')+fmt(delta)+'%'}</span></div>
 };
 const section=(title:string,v?:Comparison)=>!v?null:<section className="outcome-comparison"><h4>{title}</h4>{v.days&&<small>{v.days} giorni prima e {v.days} giorni dopo</small>}{v.beforeFrom&&v.beforeTo&&v.afterFrom&&v.afterTo&&<p className="report-period">Prima: {shortDate(v.beforeFrom)} – {shortDate(v.beforeTo)}<br/>Dopo: {shortDate(v.afterFrom)} – {shortDate(v.afterTo)}</p>}<p>{v.summary||'I dati sono in fase di raccolta.'}</p>{observed(v)&&<div className="outcome-grid">{compare('Visualizzazioni',v.beforeViews,v.afterViews)}{compare('Minuti guardati',v.beforeWatchMinutes,v.afterWatchMinutes)}{compare('Percentuale di clic',v.beforeCtr,v.afterCtr,x=>fmt(x*100)+'%')}{compare('Ricavi stimati',v.beforeRevenueUSD,v.afterRevenueUSD,x=>formats.usd.format(x))}</div>}</section>;
 return <article className="panel outcome-report">
 <span className="outcome-type">{comment?'Risposta pubblicata':ig?'Operazione Instagram':'Modifica pubblicata'}</span><h3>{t.title}</h3>
 <p className="report-period">Applicata: {formatDate(applied)}</p>
 <button className="report-action" onClick={onOpen}><div><strong>{t.kind==='VIDEO_THUMBNAIL'?'Vedi la modifica':'Vedi il testo prima e dopo'}</strong><small>{kindLabel(t)}</small></div><Icon name="arrow" size={18}/></button>
 {operational?<><h4>Verifica dell’operazione</h4><p>{u?.summary||(ig?t.feedback.message:'Intervento accettato. Il prossimo controllo verificherà il risultato su YouTube.')}</p><small>Per questo intervento verifichiamo soprattutto l’esito concreto; non attribuiamo variazioni dell’intero canale a una singola modifica.</small></>:<>
 <div className="outcome-progress"><span className={'pill '+(observed(seven)?'good':'neutral')}>{observed(seven)?'Primo responso disponibile':elapsed!==null&&elapsed>=7?'In attesa dei dati YouTube':'In osservazione'}</span><small>{elapsed===null?'Data non disponibile':elapsed+' giorni dall’applicazione'}</small><div className="meter"><span style={{width:Math.min(100,(elapsed||0)/14*100)+'%'}}/></div></div>
 {section('Primo responso · 7 giorni',seven)||<p className="muted">Il primo report confronta sette giorni completi prima e dopo la pubblicazione, escluso il giorno della modifica. YouTube può rendere disponibili i dati con alcuni giorni di ritardo.</p>}
 {section('Responso · 14 giorni',fourteen)}
 {latest&&latest!==seven&&latest!==fourteen&&(!latest.days||latest.days!==7&&latest.days!==14)&&section('Ultimo controllo intermedio',latest)}
 <div className="notice"><Icon name="clock" size={18}/><span>{elapsed!==null&&elapsed>=14?'Periodo di osservazione concluso: l’AI può proporre una nuova modifica motivata, se i dati la giustificano.':'Nuova ottimizzazione possibile dopo 14 giorni'+(reviewAt?' (dal '+formatDate(reviewAt)+')':'')+'.'}</span></div>
 <small>Il confronto descrive l’andamento osservato; non dimostra da solo che la modifica ne sia la causa.</small></>}
 <small>{u?.updatedAt?'Ultimo controllo: '+formatDate(u.updatedAt):'In attesa del prossimo controllo automatico'}</small></article>
}
function ResultCard({task:t,onOpen}:{task:Task;onOpen:()=>void}){
 return <TaskCard t={t} onOpen={onOpen}/>
}
createRoot(document.getElementById('root')!).render(<App/>);

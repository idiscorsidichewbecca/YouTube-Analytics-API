import React, {useEffect, useRef, useState} from 'react';
import {createRoot} from 'react-dom/client';
import './style.css';

type Member = {id:string;name:string;responsibility:string;active:boolean};
type Report = {id:string;weekId:string;status:string;title:string;summary:string;evidence:Record<string,unknown>};
type Feedback = {approvalStatus:string;executionStatus:string;label:string;message:string;attentionRequired:boolean};
type Task = {id:string;weekId:string;kind:string;targetId:string;title:string;reason:string;beforeText:string|null;afterText:string|null;sourceChoice?:string|null;status:string;revision:number;createdAt:string;expiresAt:string;executionDueAt:string|null;executionRetryAt?:string|null;decidedAt:string|null;completedAt:string|null;feedback:Feedback};
type Slot = {id:string;day:number;time:string;title:string;detail:string};
type Overview = {member:Member;agenda:Slot[];schedulingAllowed:boolean;reports:Report[];tasks:Task[];activeCount:number;limit:number;proposalCapacity?:Record<string,{used:number;active:number;limit:number}>;channelScore?:ChannelRating;socialDashboard?:SocialDashboard};
type Schedule = {day:number;reportTime:string;executionTime:string;enabled:boolean;revision:number;executionDay:number;editorialExpiryDay:number;editorialExpiryTime:string};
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
type Status = {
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
const kindLabel=(t:Task)=>isRelaunch(t)?'Rilancio YouTube':(({MANUAL:'Attività manuale',VIDEO_TITLE:'Titolo YouTube',VIDEO_DESCRIPTION:'Descrizione YouTube',COMMENT_REPLY:'Commenti YouTube',IG_COMMENT_REPLY:'Risposta Instagram',IG_COMMENT_HIDE:'Nascondi commento Instagram',IG_CAPTION_EDIT:'Caption Reel in coda',PLAYLIST_CREATE:'Nuova playlist',PLAYLIST_ADD:'Aggiunta a playlist',PLAYLIST_MOVE:'Ordine playlist',LOCALIZATION_ADD:'Titolo e descrizione tradotti',CAPTION_ADD:'Sottotitoli tradotti'} as Record<string,string>)[t.kind]||'Attività');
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
const testJobs=[['REPORT','Report e verifica settimana'],['RECENT','Video ultimi 28 giorni'],['MID','Video da 28 giorni a 4 mesi'],['HISTORICAL','Rilancio storico'],['RESULTS','Risultati Growth Hub']] as const;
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
 const [replyEdit,setReplyEdit]=useState<string|null>(null);
 useEffect(()=>{setReplyEdit(null)},[selected?.id,selected?.revision]);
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
  root.querySelectorAll<HTMLElement>('.task-card,.outcome-report,.story-day,.panel').forEach(element=>{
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
   const controls=Array.from(sheet?.querySelectorAll<HTMLElement>('button:not([disabled]),a[href],input:not([disabled]),select:not([disabled]),textarea:not([disabled])')||[]);
   const first=controls[0],last=controls[controls.length-1];
   if(!first||!last)return;
   if(event.shiftKey&&(document.activeElement===first||document.activeElement===sheet)){event.preventDefault();last.focus()}
   else if(!event.shiftKey&&document.activeElement===last){event.preventDefault();first.focus()}
  };
  document.addEventListener('keydown',onKey);
  return ()=>document.removeEventListener('keydown',onKey);
 },[selected?.id,busy]);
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
    const next=await api<Overview>(adminBase(s)+'/members/'+encodeURIComponent(target)+'/overview',s);
    if(rid!==runId.current)return;
    setMembers(list);setAccounts(logins);setConfig(status);setProfile(target);setData(next);
   }else{
    const next=await api<Overview>('/growth-hub/me',s);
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
  runId.current++;setSession(null);setInitial(null);setData(null);setMembers([]);setAccounts([]);setConfig(null);setProfile('');setSelected(null);setResetting(null);setResetValue('');setPassword('');setPasswordAgain('');setUser('');setError('');setToast('');setBusy(false);setTab('tasks');setLegacy(false);setFirstMode(false);setInviteCode('');setIssuedInvite(null)
 }
 async function saveReply(){
  if(!session||session.mode!=='member'||data?.member.id!=='matteo-galli'||!selected||replyEdit===null||!pending(selected))return;
  const exact=replyEdit.trim(),max=selected.kind==='IG_COMMENT_REPLY'?1000:2000;
  if(!exact||exact.length>max||exact===selected.beforeText){setError('Inserisci una risposta valida e diversa dal commento originale.');return}
  setBusy(true);setError('');
  try{
   const updated=await api<Task>('/growth-hub/tasks/'+encodeURIComponent(selected.id)+'/reply',session,'POST',{revision:selected.revision,reply:exact});
   setSelected(updated);setReplyEdit(null);setData(current=>current?{...current,tasks:current.tasks.map(t=>t.id===updated.id?updated:t)}:current);
   notify('Risposta aggiornata. Approvala per programmare la pubblicazione.');
  }catch(e){setError(e instanceof Error?e.message:'Modifica non riuscita')}
  finally{setBusy(false)}
 }
 async function decide(){
  if(!session||session.mode!=='member'||!selected||!confirm||replyEdit!==null)return;
  setBusy(true);setError('');
  try{
   await api('/growth-hub/tasks/'+encodeURIComponent(selected.id)+'/decision',session,'POST',{revision:selected.revision,decision:confirm});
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
 const quizProfile=data.member.id==='filippo';
 const emptyProfile=data.member.id==='matteo-segalla';
 const tasks=data.tasks.filter(t=>!emptyProfile&&!storyProfile&&t.kind!=='MANUAL'&&!quizProfile&&t.kind!=='VIDEO_THUMBNAIL');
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
   {tab==='tasks'&&!emptyProfile&&<Agenda key={data.member.id} session={session} slots={data.agenda} enabled={data.schedulingAllowed}/>}
   <div className="tab-content" key={data.member.id+":"+tab} aria-busy={busy}>
   {!emptyProfile&&tab==='channel'&&<><ChannelOverview rating={data.channelScore}/><InstagramRating rating={data.socialDashboard?.instagramScore}/><div className="social-navigation"><button className="report-action" onClick={()=>{setTab('comparison');window.scrollTo(0,0)}}>Confronto Reel / Shorts <Icon name="arrow"/></button><button className="report-action" onClick={()=>{setTab('suggestions');window.scrollTo(0,0)}}>Suggerimenti YouTube <Icon name="arrow"/></button></div></>}
   {tab==='publications'&&['simone','filippo'].includes(data.member.id)&&<NewPublications data={data.socialDashboard} caption={data.member.id==='simone'}/>}
   {!emptyProfile&&tab==='comparison'&&<SocialComparison data={data.socialDashboard} onBack={()=>setTab('channel')}/>}
   {!emptyProfile&&tab==='suggestions'&&<YouTubeSuggestions data={data.socialDashboard} onBack={()=>setTab('channel')}/>}
   {storyProfile&&tab==='tasks'&&<StoryTiming report={latest}/>}

   {!emptyProfile&&!storyProfile&&!quizProfile&&tab==='tasks'&&<>
    <section className="hero-card inbox-summary"><div className="summary-title"><Icon name="clock" size={20}/><span>Da approvare</span></div><div className="hero-number"><strong>{pendingTasks.length}</strong><span>{pendingTasks.length===1?'modifica':'modifiche'}</span></div>{pendingTasks.length>0?<p className="summary-note">Le modifiche approvate vengono eseguite nel rispettivo batch programmato.</p>:<p className="summary-note">Nessuna decisione in sospeso.</p>}</section>
    <div className="quick-stats"><button onClick={()=>setFilter('ongoing')}><Icon name="clock"/><strong>{ongoingTasks.length}</strong><span>In programma</span></button><button onClick={()=>setTab('results')}><Icon name="check"/><strong>{finished.filter(t=>['COMPLETED','SUCCEEDED'].includes(state(t))).length}</strong><span>Completate</span></button><button onClick={()=>setTab('results')}><Icon name="warning"/><strong>{attention}</strong><span>Da verificare</span></button></div>
    {data.proposalCapacity&&Object.keys(data.proposalCapacity).length>0&&<section className="panel"><div className="panel-heading"><h3>Capacità settimanale</h3></div>{data.member.id==='matteo-galli'&&data.proposalCapacity.YOUTUBE_COMMUNITY&&data.proposalCapacity.INSTAGRAM_COMMUNITY&&<p className="muted"><strong>Community: {data.proposalCapacity.YOUTUBE_COMMUNITY.used+data.proposalCapacity.INSTAGRAM_COMMUNITY.used}/30 proposte</strong> · obiettivo settimanale YouTube e Instagram</p>}{Object.entries(data.proposalCapacity).map(([lane,c])=><p key={lane} className="muted">{({EDITORIAL:'Ottimizzazioni editoriali',YOUTUBE_COMMUNITY:'Community YouTube',INSTAGRAM_COMMUNITY:'Community Instagram'} as Record<string,string>)[lane]||lane}: {lane.endsWith('_COMMUNITY')?c.used+' registrate':c.used+'/'+c.limit+' registrate'} · {c.active} attive</p>)}</section>}
    <div className="section-title"><h2>Proposte</h2><small>{visible.length}</small></div><div className="chips">{([{id:'all',label:'Tutte'},{id:'pending',label:'Da approvare'},{id:'ongoing',label:'In programma'}] as const).map(f=><button key={f.id} aria-pressed={filter===f.id} className={filter===f.id?'active':''} onClick={()=>setFilter(f.id)}>{f.label}</button>)}</div>
    {visible.length? <div className="task-grid">{visible.map(t=><TaskCard key={t.id} t={t} onOpen={()=>{setSelected(t);setConfirm(null)}}/>)}</div>:<Empty icon="check" title="Nessuna modifica da approvare" message={latest?'Non ci sono modifiche automatiche in questa sezione.':'Il primo report sarà disponibile dopo l’esecuzione settimanale.'}/>}
   </>}
   {emptyProfile&&tab==='tasks'&&<Empty icon="check" title="Qui non c’è niente" message="Nessuna attività assegnata."/>}
    {quizProfile&&tab==='tasks'&&(isAdmin?<Empty icon="lock" title="Quiz Star Wars" message="Solo Filippo può leggere le domande dal suo account."/>:<WeeklyQuiz session={session} refresh={data} notify={notify}/>)}
   {!emptyProfile&&!storyProfile&&!quizProfile&&tab==='reports'&&<><div className="section-title"><h2>Responso delle modifiche</h2></div><p className="muted">Solo interventi realmente applicati. Primo confronto dopo 7 giorni di dati; aggiornamenti il lunedì alle 18:30.</p>{tasks.some(t=>t.status==='APPLIED')?<div className="outcome-list">{tasks.filter(t=>t.status==='APPLIED').sort((a,b)=>Date.parse(b.completedAt||'')-Date.parse(a.completedAt||'')).map(t=><OutcomeReport key={t.id} task={t} report={data.reports.find(r=>r.weekId===t.weekId)} onOpen={()=>{setSelected(t);setConfirm(null)}}/>)}</div>:<Empty icon="chart" title="Nessun intervento da valutare" message="Il report nasce dopo l’applicazione effettiva di una modifica. Le proposte non approvate o ancora in programma non generano risultati."/>}</>}
   {!emptyProfile&&!storyProfile&&!quizProfile&&tab==='results'&&<><div className="section-title"><h2>Risultati</h2><small>{finished.length}</small></div><p className="muted">Esiti operativi del batch: qui trovi le modifiche applicate e quelle non riuscite. Per capire se hanno funzionato, apri Report.</p>{finished.length?<div className="task-grid">{finished.map(t=><ResultCard key={t.id} task={t} onOpen={()=>{setSelected(t);setConfirm(null)}}/>)}</div>:<Empty icon="check" title="Nessun esito ancora" message="Dopo l’esecuzione, vedrai qui ogni risultato con la relativa spiegazione."/>}</>}
   {tab==='settings'&&isAdmin&&config&&<><div className="section-title"><h2>Amministrazione</h2></div><AutomationStatus status={config} busy={busy} onResume={resumeAutomation}/><AutomationTests session={session} status={config} setRun={updateTest}/><section className="panel schedule-panel"><div className="panel-heading"><Icon name="settings"/><h3>Pianificazione</h3></div><p className="muted">Orari italiani. Le nuove impostazioni valgono dalle prossime settimane; le proposte già pianificate conservano le scadenze originali. Le automazioni ChatGPT esterne non vengono riprogrammate da questo pannello.</p>{config.dryRun&&<div className="notice"><Icon name="warning" size={18}/> Modalità simulazione attiva: nessuna nuova modifica su YouTube.</div>}<form onSubmit={saveSchedule}><div className="schedule-group"><h4>Report settimanale</h4><p>Apertura della settimana e raccolta dei dati.</p><div className="two"><label>Giorno<select value={config.schedule.day} onChange={e=>setConfig({...config,schedule:{...config.schedule,day:Number(e.target.value)}})}>{['Lunedì','Martedì','Mercoledì','Giovedì','Venerdì','Sabato','Domenica'].map((day,i)=><option value={i+1} key={day}>{day}</option>)}</select></label><label>Ora<input type="time" required value={config.schedule.reportTime.slice(0,5)} onChange={e=>setConfig({...config,schedule:{...config.schedule,reportTime:e.target.value}})}/></label></div></div><div className="schedule-group"><h4>Esecuzione editoriale</h4><p>Pubblicazione delle modifiche approvate.</p><div className="two"><label>Giorno<select value={config.schedule.executionDay} onChange={e=>setConfig({...config,schedule:{...config.schedule,executionDay:Number(e.target.value)}})}>{['Lunedì','Martedì','Mercoledì','Giovedì','Venerdì','Sabato','Domenica'].map((day,i)=><option value={i+1} key={day}>{day}</option>)}</select></label><label>Ora<input type="time" required value={config.schedule.executionTime.slice(0,5)} onChange={e=>setConfig({...config,schedule:{...config.schedule,executionTime:e.target.value}})}/></label></div></div><div className="schedule-group"><h4>Scadenza editoriale</h4><p>Chiusura delle proposte non approvate.</p><div className="two"><label>Giorno<select value={config.schedule.editorialExpiryDay} onChange={e=>setConfig({...config,schedule:{...config.schedule,editorialExpiryDay:Number(e.target.value)}})}>{['Lunedì','Martedì','Mercoledì','Giovedì','Venerdì','Sabato','Domenica'].map((day,i)=><option value={i+1} key={day}>{day}</option>)}</select></label><label>Ora<input type="time" required value={config.schedule.editorialExpiryTime.slice(0,5)} onChange={e=>setConfig({...config,schedule:{...config.schedule,editorialExpiryTime:e.target.value}})}/></label></div></div><label className="toggle"><div><strong>Automazione settimanale</strong><span>{config.automationHealth.some(job=>job.blockedAt)?'Bloccata dopo errori':config.schedule.enabled?'Attiva':'In pausa'}</span></div><input type="checkbox" checked={config.schedule.enabled} onChange={e=>setConfig({...config,schedule:{...config.schedule,enabled:e.target.checked}})}/></label><button className="primary full" disabled={busy}>Salva impostazioni</button></form></section><section className="panel"><div className="panel-heading"><Icon name="users"/><h3>Accessi del team</h3></div><p className="muted">Genera un invito personale per ogni account non configurato. La persona sceglierà la propria password al primo accesso.</p>{accounts.filter(a=>a.username!=='admin'||session.legacy).map(a=><div key={a.username} className="member-row"><div className="small-avatar">{nameInitials(members.find(m=>m.id===a.memberId)?.name||'Admin')}</div><div className="member-info"><strong>{members.find(m=>m.id===a.memberId)?.name||'Amministratore'}</strong><small>{a.username} · {a.configured?(a.mustChangePassword?'Primo accesso da completare':'Accesso configurato'):'Da configurare'}</small><div className="member-actions">{!a.configured?<button disabled={busy} onClick={()=>void createInvite(a)}>Genera invito</button>:<button disabled={busy} onClick={()=>{setResetting(a);setResetValue('')}}>Reimposta password</button>}{a.configured&&a.username!=='admin'&&<button disabled={busy} onClick={()=>void revoke(a)}>Disattiva</button>}</div></div></div>)}{issuedInvite&&<div className="code-box"><strong>Invito per {issuedInvite.username}</strong><p className="muted">Valido fino al {formatDate(issuedInvite.expiresAt)}. Invia il link privatamente.</p><button className="primary full" onClick={()=>{const url=location.origin+'/hub/index.html#'+new URLSearchParams({user:issuedInvite.username,invite:issuedInvite.code}).toString();void navigator.clipboard.writeText(url).then(()=>notify('Link copiato.')).catch(()=>notify('Copia il codice manualmente.'))}}> <Icon name="copy"/> Copia link di invito</button><code>{issuedInvite.code}</code><button className="text-button" onClick={()=>setIssuedInvite(null)}>Chiudi invito</button></div>}{resetting&&<form className="code-box" onSubmit={provision}><strong>Password per {resetting.username}</strong><label>Password temporanea<input type="password" autoComplete="new-password" minLength={12} value={resetValue} onChange={e=>setResetValue(e.target.value)} required/></label><button className="primary full" disabled={busy}>Salva password</button><button className="text-button" type="button" onClick={()=>{setResetting(null);setResetValue('')}}>Annulla</button></form>}</section></>}
   </div>
   
  </main>
  <HubNavigation tab={tab} pendingCount={pendingTasks.length} attention={attention}
   story={storyProfile} quiz={quizProfile} empty={emptyProfile} publications={['simone','filippo'].includes(data.member.id)}
   admin={isAdmin} blocked={!!config?.automationHealth.some(job=>job.blockedAt)}
   onChange={next=>{setTab(next);window.scrollTo({top:0,behavior:'auto'});setSelected(null);setConfirm(null);setError('')}}/>
  {selected&&<div className="overlay" onClick={()=>{if(!busy){setSelected(null);setConfirm(null)}}}>
   <section role="dialog" aria-modal="true" aria-labelledby="task-dialog-title" tabIndex={-1}
    className="sheet task-sheet" onClick={e=>e.stopPropagation()}>
    <div className="sheet-body">
     <header className="sheet-top"><span className="eyebrow">{kindLabel(selected)}</span>
      <button aria-label="Chiudi dettaglio" className="icon-btn" disabled={busy}
       onClick={()=>{setSelected(null);setConfirm(null)}}><Icon name="close"/></button>
     </header>
     <h2 id="task-dialog-title">{selected.title}</h2>
     <span className={'pill '+tone(selected)}>{selected.status==='PENDING'&&expired(selected)?'Scaduta':selected.feedback.label}</span>
     <div className="task-diff">
      {selected.beforeText!==null&&
       <div className="comparison">
        <small>{['COMMENT_REPLY','IG_COMMENT_REPLY','IG_COMMENT_HIDE'].includes(selected.kind)?'Commento originale':selected.kind==='VIDEO_TITLE'?'Titolo attuale':selected.kind==='VIDEO_DESCRIPTION'?'Descrizione attuale':'Situazione attuale'}</small>
        <p className="preserve">{selected.beforeText}</p>
       </div>}
      {selected.afterText!==null&&
       <div className="comparison proposed">
        <small>{['COMMENT_REPLY','IG_COMMENT_REPLY'].includes(selected.kind)?'Risposta da pubblicare':selected.kind==='VIDEO_TITLE'?'Nuovo titolo':selected.kind==='VIDEO_DESCRIPTION'?'Nuova descrizione':'Modifica proposta'}</small>
        {replyEdit!==null?<div className="reply-editor">
          <textarea aria-label="Modifica risposta" rows={6} maxLength={selected.kind==='IG_COMMENT_REPLY'?1000:2000} value={replyEdit} disabled={busy} onChange={e=>setReplyEdit(e.target.value)}/>
          <small>{replyEdit.length}/{selected.kind==='IG_COMMENT_REPLY'?1000:2000} caratteri</small>
          <div className="two"><button className="secondary" disabled={busy} onClick={()=>{setReplyEdit(null);setError('')}}>Annulla</button>
            <button className="primary" disabled={busy||!replyEdit.trim()||replyEdit.trim()===selected.beforeText||replyEdit.trim()===selected.afterText} onClick={()=>void saveReply()}>Salva risposta</button></div>
          <p>Il salvataggio non pubblica: dovrai approvare il nuovo testo.</p>
         </div>:<><p className="preserve">{selected.afterText}</p>
         {!isAdmin&&data.member.id==='matteo-galli'&&pending(selected)&&!confirm&&['COMMENT_REPLY','IG_COMMENT_REPLY'].includes(selected.kind)&&
          <button className="secondary full" disabled={busy} onClick={()=>setReplyEdit(selected.afterText)}>Modifica risposta</button>}</>}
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
     {isAdmin?<div className="notice">Solo il responsabile può approvare o scartare.</div>:replyEdit!==null?<div className="notice">Salva o annulla la modifica prima di approvare.</div>:confirm?
      <div className="confirmation">
       <strong>{confirm==='REJECTED'?'Scartare questa proposta?':confirm==='DONE'?'Confermi il completamento?':'Approvi questa modifica?'}</strong>
       <p>{confirm==='REJECTED'?'La proposta verrà rimossa dalla coda.':selected.kind==='MANUAL'?'L’attività rimane manuale.':'La modifica approvata verrà inviata nel prossimo batch attivo.'}</p>
       <div className="two"><button className="secondary" disabled={busy} onClick={()=>setConfirm(null)}>Annulla</button>
        <button className={confirm==='REJECTED'?'danger':'primary'} disabled={busy} onClick={()=>void decide()}>{busy?'Attendi…':'Conferma'}</button></div>
      </div>:pending(selected)?<div className="two">
       <button className="secondary" onClick={()=>setConfirm('REJECTED')}>Scarta</button>
       <button className="primary" onClick={()=>setConfirm('APPROVED')}>
        <Icon name="check" size={17}/>Approva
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
function HubNavigation({tab,pendingCount,attention,story,quiz,empty,publications,admin,blocked,onChange}:{
 tab:Tab;pendingCount:number;attention:number;story:boolean;quiz:boolean;empty:boolean;publications:boolean;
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
  {id:'tasks',icon:story?'clock':quiz?'spark':'home',label:empty?'Home':story?'Storie':quiz?'Quiz':'Proposte',primary:true},
  ...(!empty&&!story&&!quiz?[{id:'results' as const,icon:'check',label:'Esiti',primary:true},{id:'reports' as const,icon:'chart',label:'Report'}]:[]),
  ...(publications?[{id:'publications' as const,icon:'film',label:'Nuove uscite'}]:[]),
  ...(!empty?[{id:'channel' as const,icon:'channel',label:'Canale',primary:true}]:[]),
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
 {data?.publications?.length?data.publications.map(r=><article className="panel social-publication" key={r.mediaId}><h3>{r.title||'Reel Instagram'}</h3><small>{formatDate(r.publishedAt)}</small><SocialMetrics data={r} instagram/>{r.analysis&&<><h4>Analisi editoriale</h4><p>{r.analysis}</p></>}{r.graphicAdvice&&<><h4>Indicazioni grafiche per Filippo</h4><p>{r.graphicAdvice}</p></>}{safeIgLink(r.permalink)&&<a className="quiz-video-link" href={safeIgLink(r.permalink)!} target="_blank" rel="noopener noreferrer">Apri Reel <Icon name="arrow"/></a>}</article>):<Empty icon="film" title="Nessun Reel analizzato" message="La prossima raccolta caricherà i Reel pubblicati e le metriche restituite da Meta."/>}
 {caption&&<><div className="section-title"><h2>Caption dei Reel pubblicati</h2></div><p className="muted">Suggerimenti per Simone da applicare manualmente nell’app Instagram. Le caption della coda futura modificabili compariranno invece tra le proposte da approvare.</p>{(data?.captionAdvice||[]).map(r=><article key={r.mediaId} className="panel"><h3>{r.title}</h3><p>{r.reason}</p><div className="comparison"><small>Attuale</small><p>{r.before||'Nessuna caption'}</p></div><div className="comparison proposed"><small>Suggerita</small><p>{r.after}</p></div>{safeIgLink(r.permalink)&&<a className="quiz-video-link" href={safeIgLink(r.permalink)!} target="_blank" rel="noopener noreferrer">Apri Reel <Icon name="arrow"/></a>}</article>)}</>}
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
 {s?.evergreen?.length?s.evergreen.map(r=><article className="panel social-publication" key={r.taskId}><h3>{r.title}</h3><div className="social-score-row"><div><strong>{r.memberName}</strong><small>{r.kind} · {formatDate(r.appliedAt)}</small></div><span>{r.days} giorni</span></div><div className="social-compare"><div><small>Prima</small><strong>{metricText(r.beforeViews)}</strong><small>Views</small></div><div><small>Dopo</small><strong>{metricText(r.afterViews)}</strong><small>Views</small></div></div>{r.summary&&<p>{r.summary}</p>}{safeVideoLink(r.videoId)&&<a className="quiz-video-link" href={safeVideoLink(r.videoId)!} target="_blank" rel="noopener noreferrer">Apri video <Icon name="arrow"/></a>}</article>):<Empty icon="chart" title="Nessuna ripresa attribuibile a un intervento registrato" message="I risultati compariranno quando esistono confronti maturi, non quando una proposta è soltanto approvata."/>}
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
 <button className="report-action" onClick={onOpen}><div><strong>Vedi il testo prima e dopo</strong><small>{kindLabel(t)}</small></div><Icon name="arrow" size={18}/></button>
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

type QuizItem={question:string;options:string[];correct:'A'|'B'|'C'};
type QuizWeek={week:string;expiresAt:string;items:QuizItem[]};
function WeeklyQuiz({session,refresh,notify}:{session:Session;refresh:Overview;notify:(msg:string)=>void}){
 const [batch,setBatch]=useState<QuizWeek|null>(null);
 const [failed,setFailed]=useState(false);
 const [attempt,setAttempt]=useState(0);
 useEffect(()=>pollVisible(120000,async signal=>{
  try{
   const next=await api<QuizWeek>('/growth-hub/quiz',session,'GET',undefined,signal);
   if(!signal.aborted){setBatch(next);setFailed(false)}
  }catch{if(!signal.aborted){setBatch(null);setFailed(true)}}
 }),[session,refresh,attempt]);
 useEffect(()=>{
  if(!batch)return;
  const expire=()=>{setBatch(null);setAttempt(v=>v+1)};
  const check=()=>{if(Date.now()>=Date.parse(batch.expiresAt))expire()};
  const timer=window.setTimeout(expire,Math.max(1000,Date.parse(batch.expiresAt)-Date.now()));
  document.addEventListener('visibilitychange',check);
  return ()=>{window.clearTimeout(timer);document.removeEventListener('visibilitychange',check)};
 },[batch]);
 async function copy(value:string){
  if(!batch||Date.parse(batch.expiresAt)<=Date.now())return;
  try{await navigator.clipboard.writeText(value);notify('Copiato negli appunti.')}
  catch{notify('Seleziona il testo e scegli Copia.')}
 }
 if(failed)return <button className="secondary full" onClick={()=>setAttempt(v=>v+1)}>Quiz non disponibili · Riprova</button>;
 if(!batch)return <p role="status">Caricamento dei quiz…</p>;
 if(!batch.items.length||Date.parse(batch.expiresAt)<=Date.now())
  return <Empty icon="spark" title="Quiz Star Wars" message="Nessuna serie disponibile. Il lunedì alle 09:00 parte la preparazione di quattro quiz. Puoi attivare l’avviso qui sopra."/>;
 const end=new Intl.DateTimeFormat('it-IT',{timeZone:'Europe/Rome',weekday:'long',day:'numeric',month:'long'}).format(Date.parse(batch.expiresAt)-1);
 return <>
  <div className="section-title"><h2>Quiz Star Wars</h2><small>Livello difficile</small></div>
  <p className="muted">Disponibili fino a {end} alle 23:59. Tocca una riga per copiarla nello sticker di Instagram. Il segno di spunta indica la risposta giusta e resta qui.</p>
  <div className="quiz-grid">{batch.items.map((q,i)=><article className="panel quiz-card" key={batch.week+i}>
   <div className="quiz-meta"><span className="eyebrow">Quiz {i+1} di 4</span><button className="secondary" onClick={()=>void copy([q.question,...q.options].join('\n'))}><Icon name="copy" size={16}/>Copia tutto</button></div>
   <h3><button className="quiz-question" onClick={()=>void copy(q.question)}>{q.question}<Icon name="copy" size={17}/></button></h3>
   {q.options.map((option,n)=>{
    const letter='ABC'[n],correct=letter===q.correct;
    return <button key={letter} className={'quiz-option'+(correct?' right':'')} onClick={()=>void copy(option)}>
     <b>{letter}</b><span>{option}</span>{correct?<><span className="sr-only">Risposta corretta</span><Icon name="check" size={20}/></>:<Icon name="copy" size={16}/>}
    </button>
   })}
  </article>)}</div>
 </>;
}

type Preferences={topics:string[];key:string};
const weekdays=['','Lunedì','Martedì','Mercoledì','Giovedì','Venerdì','Sabato','Domenica'];
const pushUrl='/growth-hub/push/preferences';
function Agenda({session,slots,enabled}:{session:Session;slots:Slot[];enabled:boolean}){
 const [open,setOpen]=useState(false);
 const [selected,setSelected]=useState<string[]>([]);
 const [saved,setSaved]=useState<string[]>([]);
 const [registration,setRegistration]=useState<ServiceWorkerRegistration>();
 const [key,setKey]=useState('');
 const [saving,setSaving]=useState(false);
 const [message,setMessage]=useState('');
 const supported='serviceWorker' in navigator&&'PushManager' in window&&'Notification' in window&&window.isSecureContext;
 const personal=session.mode==='member';
 useEffect(()=>{
  if(!open||!personal||!supported)return;
  let live=true;
  const prepare=async()=>{
   try{
    await navigator.serviceWorker.register('/hub/reminders.js',{scope:'/hub/'});
    const reg=await navigator.serviceWorker.ready;
    const sub=await reg.pushManager.getSubscription();
    const prefs=await api<Preferences>(pushUrl,session,'POST',{endpoint:sub?.endpoint});
    if(live){const valid=prefs.topics.filter(topic=>slots.some(slot=>slot.id===topic));setKey(prefs.key);setRegistration(reg);setSaved(valid);setSelected(valid);setMessage('')}
   }catch{if(live)setMessage('Impossibile leggere le preferenze. Chiudi e riapri la legenda per riprovare.')}
  };
  void prepare();
  return ()=>{live=false};
 },[open,personal,supported,session]);
 async function save(){
  if(!registration||saving)return;
  setSaving(true);setMessage('');
  try{
   if(selected.length&&await Notification.requestPermission()!=='granted'){
    setMessage('Consenti le notifiche per Chewbecca Studio nelle impostazioni del dispositivo.');return;
   }
   let sub=await registration.pushManager.getSubscription();
   if(!sub&&selected.length){
    const raw=atob(key.replace(/-/g,'+').replace(/_/g,'/').padEnd(Math.ceil(key.length/4)*4,'='));
    sub=await registration.pushManager.subscribe({userVisibleOnly:true,applicationServerKey:Uint8Array.from(raw,c=>c.charCodeAt(0))});
   }
   if(sub){
    await api(pushUrl,session,'PUT',{endpoint:sub.endpoint,topics:selected});
    if(!selected.length)await sub.unsubscribe().catch(()=>false);
   }
   setSaved(selected);
   setMessage(selected.length?'Avvisi salvati su questo dispositivo.':'Avvisi disattivati su questo dispositivo.');
  }catch{setMessage('Salvataggio non riuscito. Verifica i permessi delle notifiche e riprova.')}
  finally{setSaving(false)}
 }
 const canChoose=personal&&supported;
 return <section className="agenda">
  <button className="agenda-trigger" aria-expanded={open} aria-controls="hub-agenda" onClick={()=>{if(!saving){setRegistration(undefined);setOpen(!open)}}}>
   <Icon name="clock"/><span><strong>Orari e notifiche</strong><small>{enabled?'Quando entrare nel Growth Hub':'Automazioni in pausa'}</small></span><Icon name="arrow" size={18}/>
  </button>
  {open&&<div id="hub-agenda">
   <p className="muted">Orari italiani. Le elaborazioni possono durare qualche minuto. {canChoose?'Seleziona gli avvisi che vuoi ricevere su questo dispositivo.':''}</p>
   {slots.map(slot=><label key={slot.id} className="agenda-slot">
    <span><small>{slot.day===0?'Alla pubblicazione':weekdays[slot.day]+' · '+slot.time.slice(0,5)}</small><strong>{slot.title}</strong><span>{slot.detail}</span></span>
    {canChoose&&<input type="checkbox" checked={selected.includes(slot.id)} disabled={!registration||saving}
     aria-label={'Avviso per '+slot.title} onChange={e=>{setMessage('');setSelected(e.target.checked?[...selected,slot.id]:selected.filter(s=>s!==slot.id))}}/>}
   </label>)}
   {personal&&<p className="muted">Su iPhone, apri il sito in Safari, scegli Condividi → Aggiungi alla schermata Home e riapri Chewbecca Studio dall’icona.</p>}
   {personal&&!supported&&<p>Le notifiche push non sono disponibili in questo browser.</p>}
   {canChoose&&<>
    <button className="primary full" disabled={!registration||saving||(!selected.length&&!saved.length)} onClick={()=>void save()}>
     {saving?'Salvataggio…':!selected.length&&saved.length?'Disattiva notifiche':'Salva notifiche'}
    </button>
    <p role="status">{message}</p>
   </>}
  </div>}
 </section>
}
createRoot(document.getElementById('root')!).render(<App/>);


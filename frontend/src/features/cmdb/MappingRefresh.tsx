import {useEffect,useRef,useState} from 'react';
import {request,type ApiResponse} from '../../api/httpClient';
import './mappingRefresh.css';

type Stats={state:string;changed:number;owners:number;identified:number};
type Job={id:number;revision:number;status:string;current_section?:string;processed:number;total:number;sections:string;datasets:string;message?:string};
const endpoint='/api/admin/cmdb/refresh';
const labels:Record<string,string>={internal_va:'Internal VA',gcp_va:'GCP VA',wiz_va:'Wiz VA',
  verizon_network_pt:'Verizon Network PT',verizon_gcp_pt:'Verizon GCP PT',appsec_findings_pt:'AppSec PT'};
const titles:Record<string,string>={QUEUED:'Mapping update queued',RUNNING:'Updating CMDB mappings',FAILED:'Mapping update failed',
  COMPLETED:'Mappings updated',UNDO_QUEUED:'Rollback queued',UNDO_RUNNING:'Restoring mappings',ROLLED_BACK:'Mappings restored'};
const active=(status:string)=>status.endsWith('RUNNING')||status.endsWith('QUEUED');
export function MappingRefresh({admin,cmdb}:{admin:boolean;cmdb:boolean}) {
  const [job,setJob]=useState<Job>();
  const [hidden,setHidden]=useState('');
  const [error,setError]=useState('');
  const [busy,setBusy]=useState(false);
  const [revision,setRevision]=useState(0);
  const previous=useRef<string>();
  useEffect(()=>{
    const controller=new AbortController();
    let timer:number;
    const check=async()=>{
      let delay=admin&&cmdb?5000:30000;
      try{
        const result=await request<ApiResponse<Job>>(admin?endpoint:'/api/mapping-revision',{signal:controller.signal});
        if(controller.signal.aborted)return;
        setError(e=>e.startsWith("Could not check")?"":e);
        const j=result.data;
        if(j?.id){
          const version=j.id+'-'+j.revision+'-'+j.status;
          if(previous.current!==undefined && previous.current!==version && ['COMPLETED','ROLLED_BACK'].includes(j.status))
            window.dispatchEvent(new Event('vapt:mappings-updated'));
          previous.current=version;
          if(admin)setJob(j);
          if(active(j.status))delay=1800;
        }else previous.current="";
      }catch{if(!controller.signal.aborted && admin && cmdb)setError('Could not check mapping progress. Retrying…');}
      if(!controller.signal.aborted)timer=window.setTimeout(check,document.hidden?30000:delay);
    };
    const restart=()=>{setError('');setRevision(n=>n+1);};
    window.addEventListener('vapt:cmdb-activated',restart);
    window.addEventListener('focus',restart);
    void check();
    return ()=>{controller.abort();window.clearTimeout(timer);window.removeEventListener('vapt:cmdb-activated',restart);window.removeEventListener('focus',restart);};
  },[revision,admin,cmdb]);
  if(!admin)return null;
  if(!job)return error&&cmdb?<p role="alert">{error}</p>:null;
  const sections:Record<string,Stats>=JSON.parse(job.sections);
  const rows=Object.entries(sections);
  const running=active(job.status);
  const undo=job.status.startsWith('UNDO');
  const key=job.id+'-'+job.revision+'-'+job.status;
  const current=job.current_section||'';
  const value=job.total?Math.min(0.98,job.processed/job.total):0;
  const done=rows.length;
  const progress=running?Math.min(99,Math.floor(100*(done+value)/6)):100;
  const total=rows.reduce((sum,[,item])=>sum+item.changed,0);
  async function action(kind:'rollback'|'retry'){
    if(kind==='rollback'&&!window.confirm('Restore the previous CMDB versions and ownership mappings? Comments and remediation updates will be preserved.'))return;
    setBusy(true);setError('');
    try{
      await request(endpoint+'/'+job!.id+'/'+kind,{method:'POST'});
      setRevision(n=>n+1);
    }catch(e){setError((e as ApiResponse<unknown>).error?.message||'Could not start the requested action.');}
    finally{setBusy(false);}
  }
  if(hidden===key || (!cmdb&&!running&&!job.status.endsWith('FAILED')))
    return cmdb||running?<button className="text-button" onClick={()=>setHidden('')}>CMDB mappings · {titles[job.status]}</button>:null;
  return <aside className={'mapping-refresh report-card'+(running?' mapping-popup':'')} aria-label="CMDB mapping update">
    <div className="mapping-title"><strong role="status">{titles[job.status]}</strong>
      <button className="text-button" onClick={()=>setHidden(key)}>{running?'Minimize':'Dismiss'}</button></div>
    <small>{Object.keys(JSON.parse(job.datasets)).map(k=>k.replace(/_/g,' ')).join(' · ')}</small>
    {running&&<><p>{undo?'Restoring previous owners and inventory':labels[current]||current||'Waiting for the report worker'}
      {job.total>0?' · '+job.processed.toLocaleString()+' / '+job.total.toLocaleString()+' distinct inputs':''}</p>
      <progress aria-label="Mapping progress" max={100} value={undo||job.status==='QUEUED'?undefined:progress}/>
      <small>{undo?'Restoring all affected reports together':done+' of 6 reports checked · '+progress+'%'} · You can continue working.</small></>}
    {rows.length>0&&<><p>{total.toLocaleString()} findings {job.status==='ROLLED_BACK'?'restored':job.status==='COMPLETED'?'updated':'with proposed changes'}</p>
      <table><thead><tr><th>Report</th><th>Changed</th><th>Owner changed</th><th>Identified</th></tr></thead>
        <tbody>{rows.map(([section,item])=><tr key={section}><td>{labels[section]}</td>
        {item.state!=='Checked'?<td colSpan={3}>{item.state}</td>:<><td>{item.changed.toLocaleString()}</td><td>{item.owners.toLocaleString()}</td><td>{item.identified.toLocaleString()}</td></>}</tr>)}</tbody></table>
      <small>Identified means an owner, asset or application was found. Counts can overlap.</small></>}
    {(job.message||error)&&<p role="alert">{error||job.message}</p>}
    {job.status==='COMPLETED'&&<button disabled={busy} className="secondary-button" onClick={()=>void action('rollback')}>Roll back CMDB update</button>}
    {job.status==='FAILED'&&<button disabled={busy} className="secondary-button" onClick={()=>void action('retry')}>Retry mapping update</button>}
  </aside>;
}

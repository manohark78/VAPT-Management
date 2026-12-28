import {useCallback,useEffect,useState} from 'react';
import {request,type ApiResponse} from '../../api/httpClient';
import {reportApiPath} from './reportApi';

interface Job {
  id:string; status:string; createdAt:string; expiresAt?:string;
  rowsWritten:number; errorMessage?:string;
}

export function Downloads({section,revision}:{section:string;revision:number}) {
  const [jobs,setJobs]=useState<Job[]>([]);
  const [error,setError]=useState('');
  const [refresh,update]=useState(0);
  const [open,show]=useState(false);
  const base=reportApiPath(section,'exports/xlsx/jobs');
  const reload=useCallback(()=>update(n=>n+1),[]);
  useEffect(()=>{
    if(revision)show(true);
    const controller=new AbortController();
    let timer:number|undefined;
    async function load(){
      try{
        const result=await request<ApiResponse<Job[]>>(base,{signal:controller.signal});
        if(controller.signal.aborted)return;
        const next=result.data||[];
        setJobs(next);setError('');
        if(next.some(job=>['RUNNING','QUEUED'].includes(job.status))){
          timer=window.setTimeout(load,document.hidden?15000:2500);
        }
      }catch{
        if(!controller.signal.aborted){setError('Could not refresh downloads.');timer=window.setTimeout(load,15000);}
      }
    }
    void load();
    return ()=>{controller.abort();window.clearTimeout(timer);};
  },[base,revision,refresh]);
  async function cancel(id:string){
    if(!confirm('Cancel this Excel export?')) return;
    try{await request(base+'/'+id+'/cancel',{method:'POST'});reload();}
    catch{setError('Could not cancel this job. Refresh its status.');}
  }
  if(!jobs.length&&!error)return null;
  return <details className="report-card download-list" open={open} onToggle={e=>show(e.currentTarget.open)}>
    <summary>Excel downloads · {jobs[0]?.status.toLowerCase()||'unavailable'}</summary>
    {error&&<p role="alert">{error}</p>}
    <button className="text-button" onClick={reload}>Refresh</button>
    {jobs.map(j=><div className="download-row" key={j.id}>
      <time>{new Date(j.createdAt).toLocaleString()}</time>
      <span>{j.status} · {j.rowsWritten.toLocaleString()} rows</span>
      {j.errorMessage&&<span>{j.errorMessage}</span>}
      {j.status==='COMPLETED'&&<a href={base+'/'+j.id+'/download'}>Download Excel{j.expiresAt?' · expires '+new Date(j.expiresAt).toLocaleString():''}</a>}
      {['QUEUED','RUNNING'].includes(j.status)&&<button className="text-button" onClick={()=>void cancel(j.id)}>Cancel export</button>}
    </div>)}
  </details>;
}

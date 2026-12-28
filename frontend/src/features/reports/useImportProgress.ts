import { useEffect, useRef, useState } from 'react';
import { ApiResponse, request } from '../../api/httpClient';
import { reportApiPath } from './reportApi';

export interface ImportProgress {
  batchId: string;
  originalFilename: string;
  reportDate: string | null;
  status: string;
  currentStage: string;
  processing: boolean;
  message: string;
  rowsProcessed: number;
  rowsTotal: number;
  resolvedFindings: number;
  stagePercent: number | null;
  startedAt: string | null;
  completedAt: string | null;
}

export function useImportProgress(reportType:string,enabled:boolean) {
  const key='vapt:batch:'+reportType;
  const [progress,setProgress]=useState<ImportProgress|null>(null);
  const [pollRevision,setPollRevision]=useState(0);
  const [completionRevision,setCompletionRevision]=useState(0);
  const [revision,restart]=useState(0);
  const [issue,setIssue]=useState('');
  const last=useRef('');
  const track=(id:string)=>{
    setProgress(null);
    localStorage.setItem(key,id);
    restart(n=>n+1);
  };
  useEffect(()=>{
    if(!enabled)return;
    let timer:number|undefined;
    let busy=false;
    let previousStatus="";
    const controller=new AbortController();
    let id=localStorage.getItem(key);
    const schedule=()=>{timer=window.setTimeout(poll,document.hidden?15000:2000);};
    async function poll(){
      if(busy||controller.signal.aborted)return;
      busy=true;
      if(timer!==undefined) window.clearTimeout(timer);
      timer=undefined;
      try {
        const url=reportApiPath(reportType,id?'imports/'+id+'/progress':'imports/progress');
        const next=(await request<ApiResponse<ImportProgress|null>>(url,{signal:controller.signal})).data||null;
        if(controller.signal.aborted)return;
        setIssue('');
        setProgress(next);
        if (previousStatus !== next?.status) setPollRevision(n=>n+1);
        previousStatus = next?.status || "";
        if(next?.processing){
          id=next.batchId;
          localStorage.setItem(key,id);
          schedule();
        }else{
          localStorage.removeItem(key);
          if(next){
            const marker=next.batchId+next.status;
            if(marker!==last.current && ['COMMITTED','ROLLED_BACK'].includes(next.status)) setCompletionRevision(n=>n+1);
            last.current=marker;
          }
        }
      } catch(e) {
        if(controller.signal.aborted)return;
        if(id && (e as ApiResponse<unknown>)?.error?.code==='RESOURCE_NOT_FOUND'){
          localStorage.removeItem(key); id=null;
        }
        setIssue('Progress temporarily unavailable. Retrying…');
        schedule();
      }finally{busy=false;}
    }
    const resume=()=>{if(!document.hidden) { id=localStorage.getItem(key); void poll(); }};
    const sync=(event:StorageEvent)=>{if(event.key===key && event.newValue)restart(n=>n+1);};
    window.addEventListener("storage",sync);
    document.addEventListener('visibilitychange',resume);
    void poll();
    return ()=>{controller.abort();window.clearTimeout(timer);document.removeEventListener('visibilitychange',resume);window.removeEventListener('storage',sync);};
  },[reportType,enabled,key,revision]);
  return {progress,pollRevision,completionRevision,track,issue};
}

import {snapshotDates} from './snapshotDates';
import React, { useEffect, useState } from 'react';
import { ApiResponse, request } from '../../api/httpClient';
import type { ReportSection } from './reportTypes';
import { reportApiPath } from './reportApi';

interface Batch { id:string; reportDate:string|null; publishedAt:string }
interface Section {
  id:string; batch:Batch|null; baseline:Batch|null; baselineOpen:number|null; remaining:number|null;
  open:number|null; closed:number|null; unanswered:number|null; missed:number|null; unidentified:number|null;
  severity:Record<string,number>;
}
interface Owner { name:string; open:number; unanswered:number; reportsWithoutResponse:number; missed:number }
interface Overview { asOf:string; sections:Section[]; owners:Owner[] }
interface TrendPoint { id:string; label:string; openFindings:number; closedFindings:number; newFindings:number; reopenedFindings:number; carriedForwardFindings:number }
interface Props { sections:readonly ReportSection[]; onSelect:(id:string)=>void }

const path='/api/reports/executive/exports/';
const number=(n:number|null)=>n==null?'—':n.toLocaleString();
const publication=(date:string)=>new Date(date).toLocaleString('en-IN',{timeZone:'Asia/Kolkata'})+' IST';
const scan=(b:Batch|null)=>b?.reportDate??(b?publication(b.publishedAt):'Unavailable');

export const ExecutiveDashboardPage:React.FC<Props> = ({sections,onSelect}) => {
  const [from,setFrom]=useState('');
  const [to,setTo]=useState('');
  const [params,setParams]=useState('');
  const [revision,setRevision]=useState(0);
  const [exporting,setExporting]=useState(false);
  const [exportMessage,setExportMessage]=useState('');
  useEffect(()=>{
    const reload=()=>setRevision(n=>n+1);
    window.addEventListener('vapt:mappings-updated',reload);
    return ()=>window.removeEventListener('vapt:mappings-updated',reload);
  },[]);
  async function downloadDeck(url:string) {
    setExporting(true);setExportMessage('Preparing executive PowerPoint…');
    try{
      const response=await fetch(url);
      if(!response.ok||!response.headers.get('content-type')?.includes('presentation'))throw new Error();
      setExportMessage('Downloading PowerPoint…');
      const file=URL.createObjectURL(await response.blob());
      const link=document.createElement('a');link.href=file;link.download='vapt-executive-summary.pptx';
      document.body.appendChild(link);link.click();link.remove();
      window.setTimeout(()=>URL.revokeObjectURL(file),60000);
      setExportMessage('PowerPoint ready. Check your browser downloads.');
    }catch{setExportMessage('PowerPoint export failed. Refresh the snapshot and try again.');}
    finally{setExporting(false);}
  }
  const [data,setData]=useState<Overview>();
  const [error,setError]=useState('');
  const [trends,setTrends]=useState<Record<string,TrendPoint[]|null>>({});
  const [showTrend,setShowTrend]=useState(false);
  const {today,latestBaseline,invalid}=snapshotDates(from,to);
  useEffect(()=>{
    const controller=new AbortController();
    setData(undefined);setError('');
    void request<ApiResponse<Overview>>(path+'snapshot?'+params,{signal:controller.signal}).then(r=>{
      if(controller.signal.aborted) return;
      if(!r.data) throw new Error('No snapshot was returned');
      setData(r.data);
    }).catch(e=>{if(!controller.signal.aborted)setError(e instanceof Error?e.message:'Overview unavailable');});
    return ()=>controller.abort();
  },[params,revision]);
  useEffect(()=>{
    if(!showTrend)return;
    const controller=new AbortController();
    setTrends({});
    void (async()=>{
      for(const section of sections) {
        if(controller.signal.aborted)return;
        try {
          const r=await request<ApiResponse<{trend:TrendPoint[]}>>(reportApiPath(section.id,'dashboard/reconciliation'),{signal:controller.signal});
          if(!controller.signal.aborted)setTrends(t=>({...t,[section.id]:r.data?.trend??null}));
        } catch { if(!controller.signal.aborted)setTrends(t=>({...t,[section.id]:null})); }
      }
    })();
    return ()=>controller.abort();
  },[showTrend,sections]);
  const available=data?.sections.filter(s=>s.batch)??[];
  const total=(field:'open'|'closed'|'unanswered'|'unidentified'|'missed')=>available.length?number(available.reduce((a,b)=>a+(b[field]??0),0)):'—';
  const name=(s:Section)=>sections.find(x=>x.id===s.id)?.name??s.id;
  return <section className="report-page">
    <div className="report-page-heading">
      <div><div className="eyebrow">OVERVIEW</div><h2>Executive Dashboard</h2>
      <p>All six VA and PT sections. Dates use publication time in India. Leave the baseline blank to compare each report with its previous scan.</p></div>
      {available.length>0 && data && <div><button className="secondary-button" disabled={exporting} onClick={()=>void downloadDeck(path+'executive/pptx?snapshotAt='+encodeURIComponent(data.asOf)+(params?'&'+params:''))}>{exporting?'Exporting…':'Export PowerPoint'}</button>
        {exporting&&<progress className="export-progress" aria-label="Preparing PowerPoint"/>}
        {exportMessage&&<p role="status">{exportMessage}</p>}</div>}
    </div>
    <form className="report-actions" onSubmit={event=>{
      event.preventDefault();
      if(invalid)return;
      const values=new URLSearchParams();
      if(from)values.set('fromDate',from);
      if(to)values.set('toDate',to);
      setParams(values.toString());setRevision(v=>v+1);
    }}>
      <label>Baseline <input type="date" max={latestBaseline} value={from} onChange={e=>setFrom(e.target.value)}/></label>
      <label>As of <input type="date" max={today} value={to} onChange={e=>setTo(e.target.value)}/></label>
      <button disabled={invalid} className="primary-button">Apply dates</button>
      <button type="button" className="secondary-button" onClick={()=>{setFrom('');setTo('');setParams('');setRevision(x=>x+1)}}>Latest</button>
      {invalid&&<span role="alert">Use today or earlier for the snapshot and an earlier date for the baseline.</span>}
    </form>
    {error?<p role="alert">{error}</p>:!data?<p role="status">Loading published snapshots…</p>:<>
      <p role="status">{publication(data.asOf)} · {available.length!==data.sections.length?'Partial totals · ':''}{available.length} of {data.sections.length} sections published</p>
      <div className="metric-grid">{([['Open findings','open'],['Closed findings','closed'],['No response','unanswered'],['Missed dates','missed'],['Unidentified mappings','unidentified']] as const).map(([label,key])=><div key={key}><span>{label}</span><strong>{total(key)}</strong></div>)}</div>
      <article className="report-card"><h3>Published scan comparison</h3>
        <p className="muted">Still open tracks the original baseline findings. Open now also includes findings outside that baseline. Unidentified counts each open finding missing an owner email, CM5, CM6 or application once.</p>
        <div className="history-table-wrap"><table className="history-table"><thead><tr>{['Report','Baseline scan','Baseline open','Still open','Scan','Open now','Closed','No reply','Missed','Unidentified'].map(h=><th key={h}>{h}</th>)}</tr></thead>
        <tbody>{data.sections.map(s=><tr key={s.id}><td>{name(s)}</td><td>{scan(s.baseline)}</td><td>{number(s.baselineOpen)}</td><td>{number(s.remaining)}</td><td title={s.batch?publication(s.batch.publishedAt):undefined}>{scan(s.batch)}</td>
          {[s.open,s.closed,s.unanswered,s.missed,s.unidentified].map((n,i)=><td key={i}>{number(n)}</td>)}</tr>)}</tbody></table></div>
      </article>
      <article className="report-card"><h3>Owners with outstanding updates</h3>
        <p className="muted">A date, validation request or false-positive action counts as a response after the latest reopening.</p>
        {data.owners.length?<div className="history-table-wrap"><table className="history-table"><thead><tr><th>Owner</th><th>Open</th><th>No response</th><th>Reports without response</th><th>Missed dates</th></tr></thead>
        <tbody>{data.owners.map(o=><tr key={o.name}><td>{o.name}</td><td>{number(o.open)}</td><td>{number(o.unanswered)}</td><td>{o.reportsWithoutResponse}</td><td>{number(o.missed)}</td></tr>)}</tbody></table></div>:<p>No mapped owner gaps in the published data.</p>}
      </article>
      <div className="report-section-grid">{data.sections.map(s=><button key={s.id} className="report-section-tile executive-tile" onClick={()=>onSelect(s.id)}><h3>{name(s)}</h3><p>{s.batch?number(s.open)+' open · '+number(s.closed)+' closed':'No published scan'}</p>
        <div className="executive-breakdown">{Object.entries(s.severity).sort((a,b)=>b[1]-a[1]).slice(0,4).map(([k,v])=><span key={k}>{k}<b>{number(v)}</b></span>)}</div><span className="text-button">Open current report →</span></button>)}</div>
    </>}
    <article className="report-card"><button className="secondary-button" aria-expanded={showTrend} onClick={()=>setShowTrend(v=>!v)}>{showTrend?'Hide':'Show'} latest report trends</button>
      {showTrend&&<div className="history-table-wrap"><table className="history-table"><thead><tr><th>Report</th><th>Latest scans</th><th>Open</th><th>Closed</th><th>New</th><th>Reopened</th><th>Carried</th></tr></thead><tbody>
        {sections.flatMap(s=>trends[s.id]?.length?trends[s.id]!.map(t=><tr key={s.id+t.id}><td>{s.name}</td><td>{t.label}</td><td>{number(t.openFindings)}</td><td>{number(t.closedFindings)}</td><td>{number(t.newFindings)}</td><td>{number(t.reopenedFindings)}</td><td>{number(t.carriedForwardFindings)}</td></tr>):[<tr key={s.id}><td>{s.name}</td><td colSpan={6}>{trends[s.id]===undefined?'Loading…':trends[s.id]===null?'Unavailable':'No reports'}</td></tr>])}
      </tbody></table></div>}
    </article>
  </section>;
};

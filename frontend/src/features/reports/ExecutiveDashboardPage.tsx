import React, { useEffect, useState } from 'react';
import { ApiResponse, request } from '../../api/httpClient';
import { ReportSection } from './ReportSectionPage';
import { reportApiPath } from './reportApi';
import { APPSEC_REPORT_ID } from './reportTypes';

interface Dashboard { reportSectionId:string; openFindings:number; closedFindings:number; riskRating:Record<string,number>; remediation:Record<string,number>; }
interface TrendPoint { id:string; reportDate:string; openFindings:number; closedFindings:number; newFindings:number; reopenedFindings:number; carriedForwardFindings:number; }
interface Props { sections:readonly ReportSection[]; onSelect:(id:string)=>void; }
export const ExecutiveDashboardPage:React.FC<Props> = ({sections,onSelect}) => {
  const general=sections.filter(s=>s.id!==APPSEC_REPORT_ID);
  const [data,setData]=useState<Record<string,Dashboard>>({}); const [errors,setErrors]=useState<Record<string,string>>({}); const [loading,setLoading]=useState(true);
  const [trends,setTrends]=useState<Record<string,TrendPoint[]>>({});
  useEffect(()=>{
    const controller = new AbortController();
    setLoading(true);
    setData({}); setErrors({}); setTrends({});
    Promise.allSettled(general.map(async section=>{
      try {
        const result=await request<ApiResponse<Dashboard>>(reportApiPath(section.id, 'dashboard/summary'), { signal: controller.signal });
        if (!controller.signal.aborted && result.data) setData(current=>({...current,[section.id]:result.data!}));
      } catch(e){
        if (!controller.signal.aborted) {
          setErrors(current=>({...current,[section.id]:e instanceof Error?e.message:'dashboard unavailable'}));
        }
      }
    }))
    .finally(()=>{if(!controller.signal.aborted)setLoading(false);});
    void Promise.allSettled(general.map(async section=>{
      try { const result=await request<ApiResponse<{trend:TrendPoint[]}>>(reportApiPath(section.id,'dashboard/reconciliation'),{signal:controller.signal});
        if(!controller.signal.aborted)setTrends(current=>({...current,[section.id]:result.data?.trend||[]}));
      } catch { /* Keep the executive summary available when history is unavailable. */ }
    }));
    return()=>{ controller.abort(); };
  },[general.map(s=>s.id).join('|')]);
  const total=(field:'openFindings'|'closedFindings')=>Object.values(data).reduce((sum,d)=>sum+d[field],0);
  return <section className="report-page"><div className="report-page-heading"><div><div className="eyebrow">OVERVIEW</div><h2>Executive Dashboard</h2><p>Current authorized snapshot across the five UID-based VA/PT sections. AppSec remains independent.</p></div></div>
    {loading&&<p className="muted">Loading scoped section summaries… Results appear as each section is ready.</p>}
    <div className="metric-grid"><div><span>Open findings</span><strong>{total('openFindings').toLocaleString()}</strong></div><div><span>Closed findings</span><strong>{total('closedFindings').toLocaleString()}</strong></div><div><span>Included sections</span><strong>{general.length}</strong></div></div>
    <div className="report-section-grid">{general.map(section=>{const d=data[section.id];return <button key={section.id} className="report-section-tile executive-tile" onClick={()=>onSelect(section.id)}><h3>{section.name}</h3><p>{d?`${d.openFindings.toLocaleString()} open · ${d.closedFindings.toLocaleString()} closed`:errors[section.id]?`Unavailable: ${errors[section.id]}`:'Loading section…'}</p>{d&&<div className="executive-breakdown">{Object.entries(d.riskRating).sort((a,b)=>b[1]-a[1]).slice(0,4).map(([k,v])=><span key={k}>{k}<b>{v}</b></span>)}</div>}<span className="text-button">Open report →</span></button>;})}</div>
    <article className="report-card"><h3>Open and closed findings trend</h3><p className="muted">Latest committed report snapshots; each section loads independently.</p><div className="history-table-wrap"><table className="history-table"><thead><tr><th>Report section</th><th>Report date</th><th>Open</th><th>Closed</th><th>New</th><th>Reopened</th><th>Carried</th></tr></thead><tbody>{general.flatMap(section=>(trends[section.id]||[]).map(point=><tr key={`${section.id}-${point.id}`}><td>{section.name}</td><td>{point.reportDate}</td><td>{point.openFindings.toLocaleString()}</td><td>{point.closedFindings.toLocaleString()}</td><td>{point.newFindings.toLocaleString()}</td><td>{point.reopenedFindings.toLocaleString()}</td><td>{point.carriedForwardFindings.toLocaleString()}</td></tr>))}{!Object.values(trends).some(points=>points.length>0)&&<tr><td colSpan={7} className="muted">{loading?'Loading report history…':'No committed report history is available yet.'}</td></tr>}</tbody></table></div></article>
  </section>;
};

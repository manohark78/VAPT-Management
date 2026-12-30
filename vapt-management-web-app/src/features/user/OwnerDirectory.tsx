import {useState} from 'react';
import {request,ApiResponse} from '../../api/httpClient';

const fields = ['ips','apps','cm5','cm6','plan1','plan2'] as const;
type Owner = {owner:string; email:string} & Record<typeof fields[number],string[]>;

export function OwnerDirectory(){
  const [rows,setRows]=useState<Owner[]>();
  const [search,setSearch]=useState('');
  const [term,setTerm]=useState('');
  const [page,setPage]=useState(0);
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState(false);
  async function load(value:string,index:number){
    setBusy(true);setError(false);
    try {
      const response=await request<ApiResponse<Owner[]>>('/api/admin/ownership?'+new URLSearchParams({search:value,page:String(index)}));
      setRows(response.data||[]);setPage(index);setTerm(value);
    } catch {setError(true);} finally {setBusy(false);}
  }
  return <article className="report-card"><h3>Owner directory</h3>
    <p>Current open findings across all six reports. Plan owners are listed for reference. Manual grants are managed separately.</p>
    <form className="scope-form" onSubmit={e=>{e.preventDefault();void load(search,0)}}>
      <input type="search" aria-label="Search owner directory" value={search} placeholder="Owner, IP, application, CM5 or CM6" onChange={e=>setSearch(e.target.value)}/>
      <button className="secondary-button" disabled={busy}>{busy?'Loading…':'Show assignments'}</button>
    </form>
    {error&&<p role="alert">Unable to load owner mappings.</p>}
    {rows&&<div className="history-table-wrap"><table className="history-table">
      <thead><tr>{['Owner','IP addresses','Applications','CM5','CM6','Plan owner 1','Plan owner 2'].map(h=><th key={h}>{h}</th>)}</tr></thead>
      <tbody>{rows.slice(0,25).map(r=><tr key={JSON.stringify([r.owner,r.email])}><td>{r.owner}<br/>{r.email}</td>
        {fields.map(k=><td key={k}>{r[k].length>2?<details><summary>{r[k].length} values</summary>{r[k].join(', ')}</details>:r[k].join(', ')||'—'}</td>)}</tr>)}</tbody>
    </table>{!rows.length&&<p>No current assignments.</p>}
      <button disabled={busy||!page} onClick={()=>void load(term,page-1)}>Previous</button> Page {page+1} <button disabled={busy||rows.length<=25} onClick={()=>void load(term,page+1)}>Next</button>
    </div>}
  </article>;
}

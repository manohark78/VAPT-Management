const ist = new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Kolkata'});

export function snapshotDates(from:string,to:string,now=new Date()){
  const today=ist.format(now);
  const cutoff=to && to<today ? to : today;
  const instant=Date.parse(cutoff+'T00:00:00Z');
  const latestBaseline=Number.isFinite(instant)?new Date(instant-86400000).toISOString().slice(0,10):'';
  const invalid=!latestBaseline||to>today||from>latestBaseline||from.length>10||to.length>10;
  return {today,latestBaseline,invalid};
}

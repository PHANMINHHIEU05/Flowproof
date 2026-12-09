// Các run có report.html mang dữ liệu cấu trúc mà Scenario Engine đã kiểm chứng.
const output=$('workflowResult'),statusLine=$('workflowStatus');
function refreshChoices(){
 const runs=rows.filter(r=>r.category==='scenario' && r.structured!==false && r.actions.some(a=>a.label==='Kịch bản'));
 for(const [index,id] of ['currentRun','baseRun'].entries()){
  const select=$(id),previous=select.value;select.replaceChildren();
  for(const run of runs)select.add(new Option(run.title+' · '+run.date,run.key));
  if(runs.some(r=>r.key===previous))select.value=previous;
  else if(select.length)select.selectedIndex=Math.min(index,select.length-1);
 }
}
window.refreshChoices=refreshChoices;refreshChoices();
async function payload(id){
 const row=rows.find(r=>r.key===$(id).value);
 if(!row)throw Error('Chưa chọn run.');
 const res=await fetch(row.actions.find(a=>a.label==='Kịch bản').url);
 if(!res.ok)throw Error('Không đọc được báo cáo.');
 const match=(await res.text()).match(/atob\('([A-Za-z0-9+/=]+)'\)/);
 if(!match)throw Error(row.title+' chỉ có báo cáo văn bản. Hãy chọn run có report.html.');
 return JSON.parse(new TextDecoder().decode(Uint8Array.from(atob(match[1]),c=>c.charCodeAt(0))));
}
async function api(path,query){
 const r=await fetch(path,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(query)});
 if(!r.ok)throw Error('Server trả HTTP '+r.status);
 const data=await r.json();if(data.error)throw Error(data.error);return data;
}
function action(id,message,fn){
 $(id).onclick=async()=>{
  for(const b of document.querySelectorAll('.controls button'))b.disabled=true;
  statusLine.textContent=message;output.replaceChildren();
  try{await fn()}catch(e){statusLine.textContent=e.message}
  finally{for(const b of document.querySelectorAll('.controls button'))b.disabled=false}
 };
}
function section(title,text){
 const details=element('details'),head=element('summary',title);
 details.append(head,element('pre',text));output.append(details);return details;
}
function diff(before,after){
 if(before.name!==after.name||before.route!==after.route)throw Error('Hai run phải cùng kịch bản và route.');
 const old=new Map(before.cases.map(c=>[c.id,c])),now=new Map(after.cases.map(c=>[c.id,c]));
 for(const id of new Set([...old.keys(),...now.keys()])){
  const a=old.get(id),b=now.get(id);
  if(!a||!b){section(id,a?'Thiếu trong run hiện tại':'Case mới').open=true;continue}
  const lines=[],evidence=(r,c)=>r.session+' / trace '+(c.trace??'chưa ghép');
  for(const key of ['status','body','error'])if(a.response[key]!==b.response[key])lines.push('HTTP '+key+': '+a.response[key]+' → '+b.response[key]);
  const comparable=before.complete&&after.complete&&a.trace&&b.trace&&a.counts&&b.counts;
  if(!comparable)lines.push('Thiếu bằng chứng trace; chỉ đối chiếu HTTP.');
  else{
   for(const key of new Set([...Object.keys(a.counts),...Object.keys(b.counts)])){
    const x=a.counts[key]??0,y=b.counts[key]??0;
    if(x!==y)lines.push(key+' | '+x+' → '+y)
   }
   const sequence=(r,c)=>{const ordinal=new Map();return r.spans.filter(s=>s.trace===c.trace).map((s,i)=>{ordinal.set(s.id,i+1);return (ordinal.get(s.parent)||0)+' '+s.method})};
   const x=sequence(before,a),y=sequence(after,b);
   let i=0;while(i<x.length&&i<y.length&&x[i]===y[i])i++;
   if(i<x.length||i<y.length)lines.push('Thứ tự entry #'+(i+1)+': '+(x[i]??'hết')+' → '+(y[i]??'hết'));
  }
  const title=id+' · '+a.status+' → '+b.status;
  section(title,[evidence(before,a)+' → '+evidence(after,b),...(lines.length?lines:['HTTP và các sự kiện so sánh được trùng nhau.'])].join('\n')).open=true;
 }
}
action('compareRuns','Đang đối chiếu…',async()=>{
 if($('baseRun').value===$('currentRun').value)throw Error('Hãy chọn hai run khác nhau.');
 const [a,b]=await Promise.all([payload('baseRun'),payload('currentRun')]);diff(a,b);
 statusLine.textContent='Baseline → run hiện tại. Input, build và môi trường chưa được xác minh.';
});
action('impactRun','Đang đọc Git diff và graph caller…',async()=>{
 const run=await payload('currentRun'),{report}=await api('/api/impact',{});
 const methods=[...report.matchAll(/^(ADDED|MODIFIED|REMOVED) (.+?) \| /gm)];
 for(const [,kind,method] of methods){
  const cases=run.cases.filter(c=>(c.counts?.['METHOD '+method]??0)>0);
  section(kind+' · '+method,cases.length?cases.map(c=>'Đã quan sát: '+c.id+' · trace #'+c.trace+' · '+c.counts['METHOD '+method]+' lần').join('\n'):'Chưa quan sát chữ ký này trong run đang chọn.');
 }
 section('Ảnh hưởng tiềm năng từ source',report).open=!methods.length;
 statusLine.textContent='Chọn method để xem case có bằng chứng runtime.';
});
action('runScenario','Đang chạy fixture local và ghi trace…',async()=>{
 const previous=$('currentRun').value;
 const result=await api('/api/verify',{scenario:$('scenarioChoice').value});
 await load();$('currentRun').value=result.run;if(previous)$('baseRun').value=previous;
 const row=rows.find(r=>r.key===result.run);
 if(!row)throw Error('Đã chạy, hãy làm mới danh sách.');
 await inspect(row,row.actions.find(a=>a.label==='Kịch bản').url,$('runScenario'));
 statusLine.textContent='Đã chọn run mới. Có thể đối chiếu với baseline.';
});
fetch('/api/config').then(r=>r.json()).then(d=>{
 for(const name of d.scenarios)$('scenarioChoice').add(new Option(name,name));
 $('impactRun').title=d.module;
}).catch(()=>statusLine.textContent='Hãy khởi động lại server để dùng chức năng chạy scenario.');

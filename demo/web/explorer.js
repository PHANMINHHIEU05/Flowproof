const $ = id => document.getElementById(id);
const el = (tag, text) => Object.assign(document.createElement(tag), {textContent:text || ''});
const short = signature => signature?.split('(')[0].split('.').slice(-2).join('.') || '';
const method = step => step.target ? short(step.target).split('.').pop() :
    (step.expression || '').match(/\.([\w$]+)\([^()]*\)$/)?.[1];
const labels = {loggedUserId:'Lấy user ID',createReport:'Tạo report',validateReport:'Kiểm tra dữ liệu report',
    buildReport:'Tạo đối tượng report',buildReportMetadata:'Tạo đối tượng metadata',
    createReportMetadata:'Tạo metadata',recursive:'Tính đệ quy'};
let endpoints=[], flow, endpoint, request, hits=new Map(), generation=0;
const evidenceUpdates=new Map();
async function get(url){
    const res=await fetch(url);
    if(!res.ok) throw Error('Không đọc được dữ liệu (HTTP '+res.status+'). Kiểm tra module và log web local.');
    return res.json();
}
function search(){
    const words=$('search').value.trim().toLowerCase().split(/\s+/);
    const rows=endpoints.filter(e=>words.every(w=>(e.verb+' '+e.path+' '+e.handler).toLowerCase().includes(w)));
    $('results').replaceChildren();
    for(const e of rows.slice(0,40)){
        const b=el('button',e.verb+' '+e.path); b.append(el('small',e.handler)); b.onclick=()=>openEndpoint(e); $('results').append(b);
    }
    $('notice').textContent=rows.length>40?'Hiện 40 / '+rows.length+' endpoint. Gõ thêm để thu hẹp.':rows.length+' endpoint phù hợp.';
}
function url(extra={}){
    return '/api/endpoint-flow?'+new URLSearchParams({handler:endpoint.handler,...extra});
}
async function openEndpoint(e){
    const seq=++generation; endpoint=e; flow=null; $('view').hidden=true; $('notice').textContent='Đang đọc luồng theo source…';
    try{
        const data=await get(url()); if(seq!==generation)return;
        flow=data; request=null; hits.clear(); $('route').textContent=e.verb+' '+e.path; $('handler').textContent=e.handler;
        $('requests').replaceChildren(new Option('Theo source',''));
        data.requests.forEach((r,i)=>$('requests').add(new Option(r.label+' · '+(r.raw?'#'+r.trace:r.run),i)));
        $('changes').textContent=''; $('report').hidden=true; $('view').hidden=false;
        $('notice').textContent=data.warnings?data.warnings+' cảnh báo phân tích. Luồng có thể thiếu bước.':'';
        $('finder').hidden=true; $('choose').hidden=false; draw(); $('view').scrollIntoView({block:'start'});
    }catch(err){if(seq===generation)$('notice').textContent=err.message}
}
function proof(step,title,state,spans){
    const d=$('detail'); d.replaceChildren(el('strong',title));
    for(const [key,value] of Object.entries({'Phương thức chứa bước':step.caller,'Đích gọi':step.target,
        'Source':step.location,'Biểu thức':step.expression||step.assignment||step.description,
        'Điều kiện và callback':step.contexts.map(c=>c.description+' · '+c.location).join('\n'),
        'Bằng chứng':state,'Span cha → con':spans.join(', '),'Lý do chưa phân giải':step.reason})){
        if(value)d.append(el('small',key),el('pre',value));
    }
    if(matchMedia('(max-width:760px)').matches)d.scrollIntoView();
}
function updateMode(){
    $('mode').textContent=request?'Đã quan sát trong request '+request.label+' · HTTP '+(request.http||'chưa ghi')+
        ' · '+(request.complete?'cùng thread':'trace chưa đầy đủ')+' · Phiên bản source lúc ghi chưa xác minh.':
        'Đang xem các đường có thể đi theo source'+(flow.requests.length?'':' · Chưa có trace phù hợp.');
}
function conditionLabel(context){
    const branch=/^if \((.*)\) \[(then|else|condition)\]$/.exec(context.description);
    if(branch)return ({then:'Nếu ',else:'Nếu sai · ',condition:'Kiểm tra '})[branch[2]]+branch[1];
    const guard=/^continue via else of if \((.*)\); then ends with (return|throw)$/.exec(context.description);
    if(guard)return 'Đi tiếp khi điều kiện sai · '+guard[1];
    return context.description;
}
function draw(){
    evidenceUpdates.clear();
    const graph=$('graph'); graph.replaceChildren(); $('detail').textContent='Chọn một bước để xem bằng chứng.';
    updateMode();
    function expand(owner,box,path){
        const steps=[...(flow.graph[owner]||[])];
        if(owner===flow.root.signature)steps.push(...flow.assignments);
        const line=s=>Number(s.location.match(/:(\d+)(?::\d+)?$/)?.[1]);
        steps.sort((a,b)=>line(a)-line(b));
        let lastKey,group;
        for(const s of steps){
            const name=method(s);
            const contexts=s.contexts.filter(c=>!['return','throw'].includes(c.kind));
            if(!$('technical').checked && (/^(get[A-Z]|set[A-Z]|convert|map$|flatMap$|valueOf$|toString$|parseInt$)/.test(name||'') ||
                s.description==='return expression' && !contexts.length))continue;
            const key=contexts.map(conditionLabel).join(' → ');
            if(key!==lastKey){
                group=box;
                if(key){group=el('div');group.className='branch';group.append(el('b',key));box.append(group)}
                lastKey=key;
            }
            for(const target of [s.target,...(flow.dispatch[s.target]||[])]){
                const dispatch=target!==s.target;
                const exitLabel=s.description==='return expression'?'Trả kết quả':s.description;
                const title=dispatch?'Implementation có thể được gọi':s.assignment||exitLabel||
                    (target?.includes('.Single.error(')?'Trả lỗi':target?.includes('KafkaProducerService.sendMessage(')?'Gọi gửi thông điệp Kafka':labels[name]||name||s.expression);
                const b=el('button',title), badge=el('small');
                b.append(badge);
                function update(){
                    const spans=hits.get(owner+' → '+target)||[];
                    const state=spans.length?'Đã quan sát trong request · '+spans.length+' lượt theo cặp method':
                        s.expression&&!target?'Chưa phân giải':'Theo source';
                    const matched=request?.http && s.httpStatus===request.http.split('/')[0];
                    b.className='step '+(spans.length||matched?'hit':!target&&s.expression?'unknown':'');
                    badge.textContent=[short(target),state,matched?'Khớp mã HTTP ghi nhận':''].filter(Boolean).join(' · ');
                    const show=()=>proof({...s,target},title,state,spans);
                    if(b.getAttribute('aria-pressed')==='true')show();
                    b.onclick=()=>{graph.querySelector('[aria-pressed=true]')?.removeAttribute('aria-pressed');
                        b.setAttribute('aria-pressed','true');show()};
                }
                update();evidenceUpdates.set(b,update);
                if(path.has(target))badge.append(document.createTextNode(" · Đệ quy ↩"));
                group.append(b);
                if(flow.graph[target]?.length&&!path.has(target)){
                    const details=el('details'), next=el('div');details.append(el('summary','Bên trong '+short(target)),next);group.append(details);
                    const fill=()=>{if(!next.childElementCount)expand(target,next,new Set([...path,target]))};
                    details.ontoggle=()=>{if(details.open)fill()};
                    details.prepare=fill;
                }
            }
        }
    }
    expand(endpoint.handler,graph,new Set([endpoint.handler]));
    window.dispatchEvent(new Event("flow-tree"));
}
$('requests').onchange=async()=>{
    const seq=++generation, choice=$('requests').value; request=null; hits.clear(); $('report').hidden=true; updateMode(); evidenceUpdates.forEach(fn=>fn());
    if(choice==='')return;
    const r=flow.requests[choice];
    try{
        const spans=await get(url({run:r.run,trace:r.trace})); if(seq!==generation)return;
        const parents=new Map(spans.map(s=>[s.id,s.method]));
        for(const s of spans){
            if(!parents.has(s.parent))continue;
            const key=parents.get(s.parent)+' → '+s.method;
            if(!hits.has(key))hits.set(key,[]); hits.get(key).push(s.parent+' → '+s.id);
        }
        request=r;updateMode();evidenceUpdates.forEach(fn=>fn()); if(r.raw)return;
        const runs=await get('/api/runs'); if(seq!==generation)return;
        const action=runs.find(row=>row.key==='scenario-runs/'+r.run)?.actions.find(a=>a.label==='Kịch bản');
        if(action){$('report').href=action.url;$('report').hidden=false}
    }catch(err){if(seq===generation)$('notice').textContent=err.message}
};
$('impact').onclick=async()=>{
    const current=flow; $('changes').textContent='Đang kiểm tra thay đổi Git…';
    try{
        const res=await fetch('/api/impact',{method:'POST',headers:{'Content-Type':'application/json'},body:'{}'});
        const data=await res.json(); if(data.error)throw Error(data.error); if(current!==flow)return;
        const methods=Object.keys(flow.graph);
        const lines=data.report.split('\n').filter(l=>methods.some(m=>l.includes(m)));
        $('changes').textContent=lines.join('\n')||'Chưa tìm thấy method trên sơ đồ trong báo cáo impact.';
    }catch(err){if(current===flow)$('changes').textContent=err.message}
};
$('technical').onchange=()=>flow&&draw();
$('search').oninput=search;
get('/api/endpoints').then(rows=>{endpoints=rows;search()}).catch(err=>$('notice').textContent=err.message);

$('choose').onclick=()=>{$('finder').hidden=false;$('search').focus();$('search').select()};

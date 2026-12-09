import * as T from './vendor/three.module.min.js';
const by=id=>document.getElementById(id);
const sceneBox=by('scene'), graph=by('graph');
let renderer;
try { renderer=new T.WebGLRenderer({alpha:true,antialias:true}); } catch { /* Text view remains available. */ }
if(renderer) start();
function start(){
    const scene=new T.Scene(), camera=new T.OrthographicCamera();
    // Beveled plinth: front face carries the label, lower lip stays visible at oblique angles.
    const outline=new T.Shape();
    outline.moveTo(-102,-39);outline.lineTo(102,-39);outline.quadraticCurveTo(113,-39,113,-28);
    outline.lineTo(113,28);outline.quadraticCurveTo(113,39,102,39);outline.lineTo(-102,39);
    outline.quadraticCurveTo(-113,39,-113,28);outline.lineTo(-113,-28);outline.quadraticCurveTo(-113,-39,-102,-39);
    const geometry=new T.ExtrudeGeometry(outline,{depth:20,bevelThickness:3,bevelSize:3,bevelSegments:4});
    renderer.setPixelRatio(Math.min(devicePixelRatio,2));
    const folded=new WeakSet(), limits=new WeakMap();
    const materials=[0xe7f2fa,0x91d7c8,0xd0bcf2,0x8bd9a9].map(color=>new T.MeshStandardMaterial({color}));
    const lineMaterial=new T.LineBasicMaterial({color:0x628695});
    const observedLine=new T.LineBasicMaterial({color:0x137a54});
    scene.add(new T.HemisphereLight(0xffffff,0x7394a9,2.5));
    const light=new T.DirectionalLight(0xffffff,2);light.position.set(-1,2,3);scene.add(light);
    const group=new T.Group();scene.add(group);sceneBox.append(renderer.domElement);
    let nodes=[], selected=null, focus=new T.Vector3(), zoom=1, enabled=true;
    function paint(){
        if(sceneBox.hidden||!sceneBox.clientWidth)return;
        const w=sceneBox.clientWidth,h=sceneBox.clientHeight, a=Number(by('angle').value)*Math.PI/180;
        renderer.setSize(w,h,false);renderer.domElement.style.width='100%';renderer.domElement.style.height='100%';
        Object.assign(camera,{left:-w/2/zoom,right:w/2/zoom,top:h/2/zoom,bottom:-h/2/zoom,near:1,far:100000});
        camera.position.copy(focus).add(new T.Vector3(Math.sin(a)*12000,3800,Math.cos(a)*12000));
        camera.lookAt(focus);camera.updateProjectionMatrix();camera.updateMatrixWorld();
        for(const n of nodes){
            const p=n.position.clone().add(new T.Vector3(0,0,23)).project(camera);
            Object.assign(n.label.style,{left:(p.x+1)*w/2+'px',top:(1-p.y)*h/2+'px',width:'190px',transform:'translate(-50%,-50%) scale('+zoom+')'});
            n.label.classList.toggle('selected',selected===n.key);
            n.mesh.material=n.source?.classList.contains('hit')?materials[3]:materials[n.style];
            if(n.source){
                const badge=n.source.querySelector('small').textContent;
                n.label.firstChild.title=n.source.firstChild.textContent+' · '+badge;
                n.label.dataset.state=badge.includes('Đã quan sát')?'Đã quan sát':badge.includes('Khớp mã HTTP')?'Khớp HTTP':badge.includes('Chưa phân giải')?'Chưa phân giải':'Theo source';
            }
            if(n.edge)n.edge.material=n.source?.classList.contains('hit')?observedLine:lineMaterial;
        }
        renderer.render(scene,camera);
    }
    function rebuild(reset=false){
        if(!flow)return;
        by('sceneTools').hidden=false;sceneBox.hidden=!enabled;graph.hidden=enabled;
        for(const n of nodes){n.label.remove();n.edge?.geometry.dispose()} group.clear();nodes=[];
        let row=0;
        function node(title,depth,parent,key,style,action,details,source){
            const position=new T.Vector3(depth*300,-row++*115,-depth*75);
            const mesh=new T.Mesh(geometry,materials[style]);mesh.position.copy(position);group.add(mesh);
            let edge;
            if(parent){const top=parent.clone().add(new T.Vector3(146,0,0)),bend=new T.Vector3(top.x,position.y,top.z);
                edge=new T.Line(new T.BufferGeometry().setFromPoints([parent,top,bend,position]),lineMaterial);group.add(edge)}
            const label=document.createElement('div');label.className='nodeLabel';label.dataset.kind=['Lời gọi','Endpoint','Điều kiện',''][style];
            const b=document.createElement('button');b.textContent=title;b.title=title;b.onclick=()=>{selected=key;action?.();paint()};label.append(b);
            if(details){const plus=document.createElement('button');plus.textContent=details.open?'−':'+';plus.ariaLabel=(details.open?'Thu lại ':'Mở tiếp ')+title;
                plus.onclick=()=>{details.open=!details.open;if(details.open)details.prepare();selected=key;rebuild();center()};label.append(plus)}
            sceneBox.append(label);nodes.push({mesh,label,key,style,position,source,edge});return position;
        }
        function walk(box,depth,parent){
            const items=[...box.children].filter(item=>item.matches('.branch,.step'));
            const limit=limits.get(box)||4;
            for(const item of items.slice(0,limit)){
                if(item.matches('.branch')){
                    const pos=node(item.firstChild.textContent,depth,parent,item,2,()=>{
                        if(folded.has(item))folded.delete(item);else folded.add(item);
                        rebuild();center();
                    });
                    if(folded.has(item))walk(item,depth+1,pos);
                }else if(item.matches('.step')){
                    const details=item.nextElementSibling?.matches('details')?item.nextElementSibling:null;
                    const title=item.firstChild.textContent+(item.lastChild.textContent.includes('Đệ quy')?' ↩ Đệ quy':'');
                    const pos=node(title,depth,parent,item,0,()=>item.click(),details,item);
                    if(details?.open)walk(details.lastChild,depth+1,pos);
                }
            }
            if(items.length>limit)node('Xem tiếp · '+(items.length-limit)+' bước',depth,parent,box,0,()=>{
                limits.set(box,limit+4);rebuild();
            });
        }
        const root=node(endpoint.verb+' '+endpoint.path,0,null,graph,1,()=>{by('detail').textContent=endpoint.handler+' · '+flow.root.location});
        walk(graph,1,root);
        if(reset){selected=graph;zoom=1;focus.set(130,-175,0)}paint();
    }
    function center(){const n=nodes.find(n=>n.key===selected)||nodes[0];if(n){focus.copy(n.position);paint()}}
    by('centerTree').onclick=center;by('angle').oninput=paint;
    by('toggleTree').onclick=()=>{enabled=!enabled;by('toggleTree').textContent=enabled?'Xem dạng chữ':'Xem cây 3D';rebuild()};
    let drag;
    sceneBox.onpointerdown=e=>{if(e.target!==renderer.domElement)return;drag=[e.clientX,e.clientY];sceneBox.setPointerCapture(e.pointerId)};
    sceneBox.onpointermove=e=>{if(!drag)return;focus.x-=(e.clientX-drag[0])/zoom;focus.y+=(e.clientY-drag[1])/zoom;drag=[e.clientX,e.clientY];paint()};
    sceneBox.onpointerup=sceneBox.onpointercancel=()=>drag=null;
    sceneBox.addEventListener('wheel',e=>{e.preventDefault();zoom=Math.max(.45,Math.min(1.6,zoom*Math.exp(-e.deltaY*.001)));paint()},{passive:false});
    new MutationObserver(paint).observe(graph,{subtree:true,attributes:true,attributeFilter:['class']});
    new ResizeObserver(paint).observe(sceneBox);
    window.addEventListener('flow-tree',()=>rebuild(true));rebuild(true);
}

// Concept 2 prelude: paste after `const PAGE='73:13';`. Uses only C2 variables, C2/* styles and C2 components.
const page=await figma.getNodeByIdAsync(PAGE); await figma.setCurrentPageAsync(page);
const C2COLS=['VariableCollectionId:73:15','VariableCollectionId:73:16'];
const ALLV=(await figma.variables.getLocalVariablesAsync()).filter(v=>C2COLS.includes(v.variableCollectionId));
const VN=n=>{const v=ALLV.find(v=>v.name===n); if(!v) throw new Error('no C2 var '+n); return v;};
const STY=(await figma.getLocalTextStylesAsync()).filter(s=>s.name.startsWith('C2/')); const S=n=>{const s=STY.find(s=>s.name==='C2/'+n); if(!s) throw new Error('no style '+n); return s.id;};
for(const [f,s] of [['Schibsted Grotesk','Bold'],['Schibsted Grotesk','ExtraBold'],['Inter','Regular'],['Inter','Medium'],['Inter','Semi Bold'],['Inter','Bold'],['Material Symbols Sharp','Medium']]) await figma.loadFontAsync({family:f,style:s});
const paint=(k,node)=>{const v=VN(k); let c={r:.5,g:.5,b:.5}; try{const r=v.resolveForConsumer(node??page).value; if(r&&'r' in r) c={r:r.r,g:r.g,b:r.b};}catch(e){} return figma.variables.setBoundVariableForPaint({type:'SOLID',color:c},'color',v);};
const fill=(n,k)=>{n.fills=[paint(k,n)];};
const stroke=(n,k,w='stroke/hairline',align='INSIDE')=>{n.strokes=[paint(k,n)]; n.strokeAlign=align; if(typeof w==='string') n.setBoundVariable('strokeWeight',VN(w)); else n.strokeWeight=w;};
const bind=(n,f,k)=>{for(const x of [].concat(f)) n.setBoundVariable(x,VN(k));};
const rad=(n,k)=>bind(n,['topLeftRadius','topRightRadius','bottomLeftRadius','bottomRightRadius'],k);
const pad=(n,k,k2)=>{bind(n,['paddingLeft','paddingRight'],k); bind(n,['paddingTop','paddingBottom'],k2??k);};
const txt=async(c,s,col)=>{const t=figma.createText(); await t.setTextStyleIdAsync(S(s)); t.characters=c; fill(t,col??'text/primary'); return t;};
const wrap=t=>{t.layoutSizingHorizontal='FILL'; t.textAutoResize='HEIGHT'; return t;};
const gapOf=(f,g)=>{if(typeof g==='string') bind(f,'itemSpacing',g); else if(typeof g==='number') f.itemSpacing=g;};
const V=(name,g)=>{const f=figma.createAutoLayout('VERTICAL',{name}); f.fills=[]; gapOf(f,g); return f;};
const H=(name,g)=>{const f=figma.createAutoLayout('HORIZONTAL',{name}); f.fills=[]; gapOf(f,g); f.counterAxisAlignItems='CENTER'; return f;};
const add=(p,n,fw=true)=>{p.appendChild(n); if(fw&&'layoutSizingHorizontal' in n) n.layoutSizingHorizontal='FILL'; return n;};
const T=async(p,c,s,col)=>wrap(add(p,await txt(c,s,col)));
// ---- screen helpers (C2 components, ids in figma-state-c2.json) ----
const G=async id=>figma.getNodeByIdAsync(id);
const K={icon:await G('74:19'),status:await G('74:20'),home:await G('74:29'),button:await G('74:159'),field:await G('74:193'),nav:await G('75:43'),title:await G('75:44'),sect:await G('75:48'),tabbar:await G('75:145'),row:await G('75:169'),notice:await G('76:120'),pill:await G('76:139'),badge:await G('76:140'),chip:await G('76:148'),avatar:await G('76:157'),slot:await G('76:167'),seg:await G('76:172'),empty:await G('76:173'),alert:await G('76:200'),tab:await G('75:62')};
const VA=(set,n)=>{const v=set.type==='COMPONENT'?set:set.children.find(c=>c.name===n); if(!v) throw new Error('no variant '+n+' in '+set.name); return v;};
const setP=(inst,obj)=>{const keys=Object.keys(inst.componentProperties); const m={}; for(const[p,v] of Object.entries(obj)){const k=keys.find(k=>k.split('#')[0]===p); if(!k) throw new Error('no prop '+p+' on '+inst.name); m[k]=v;} inst.setProperties(m); return inst;};
const icon=(g,s,col)=>{const i=VA(K.icon,`Size=${s}`).createInstance(); setP(i,{Glyph:g}); if(col){const t=i.findOne(n=>n.type==='TEXT'); t.fills=[paint(col,t)];} i.name='icon'; return i;};
const btn=(v,l,o={})=>{const i=VA(K.button,`Variant=${v}, Size=${o.size??'Large'}, State=${o.state??'Default'}`).createInstance(); setP(i,{Label:l,'Show icon':!!o.icon}); if(o.icon) setP(i.findOne(n=>n.name==='leading icon'),{Glyph:o.icon}); i.name='Button'; return i;};
const field=(st,l,v,h)=>setP(VA(K.field,`State=${st}`).createInstance(),{Label:l,Value:v??'','Helper':h??'','Show helper':!!h});
const notice=(tone,title,body,action,g)=>{const n=setP(VA(K.notice,`Tone=${tone}`).createInstance(),{Title:title??'','Show title':!!title,Body:body,Action:action??'','Show action':!!action}); if(g) setP(n.findOne(x=>x.name==='icon'),{Glyph:g}); return n;};
const row=(lead,t,s,o={})=>{const r=setP(VA(K.row,`Leading=${lead}`).createInstance(),{Title:t,Subtitle:s??'','Show subtitle':!!s,'Show chevron':o.chev??true}); if(o.g) setP(r.findOne(n=>n.name==='icon'),{Glyph:o.g}); if(o.ini) setP(r,{Initials:o.ini}); return r;};
const pill=(tone,l,dot=true)=>setP(VA(K.pill,`Tone=${tone}`).createInstance(),{Label:l,'Show dot':dot});
const chip=(l,sel)=>setP(VA(K.chip,`Selected=${sel}`).createInstance(),{Label:l});
const slot=(st,d)=>setP(VA(K.slot,`State=${st}`).createInstance(),{Digit:d??' '});
const sect=(t,a)=>setP(K.sect.createInstance(),{Title:t,Action:a??'','Show action':!!a});
const divider=(inset=16)=>{const d=figma.createAutoLayout('HORIZONTAL',{name:'divider'}); d.fills=[]; d.paddingLeft=inset; const r=figma.createRectangle(); r.name='line'; r.resize(10,1); r.fills=[paint('border/subtle',r)]; d.appendChild(r); r.layoutSizingHorizontal='FILL'; return d;};
const group=(name,items,inset=74)=>{const g=V(name,0); fill(g,'bg/surface'); stroke(g,'border/subtle'); rad(g,'radius/8'); g.clipsContent=true; items.forEach((it,i)=>{ if(i>0){ add(g,divider(inset)); } add(g,it); }); return g;};
const surface=(name,gap=12,padH=16,padV=16)=>{const g=V(name,gap); fill(g,'bg/surface'); stroke(g,'border/subtle'); rad(g,'radius/8'); g.paddingLeft=g.paddingRight=padH; g.paddingTop=g.paddingBottom=padV; return g;};
const wrapRow=(name,g=8)=>{const f=H(name,g); f.layoutWrap='WRAP'; f.counterAxisSpacing=g; f.counterAxisAlignItems='MIN'; return f;};
// screen: o = {nav:'Back'|'Close'|'None', navTitle, action, title:{eyebrow,title,subtitle}, tab:['Teacher','Classes'], fixed}
const screen=async(name,o={})=>{const f=figma.createAutoLayout('VERTICAL',{name}); f.resize(393,852); f.counterAxisSizingMode='FIXED'; f.clipsContent=true; fill(f,'bg/canvas'); f.paddingBottom=o.tab?92:34; add(f,K.status.createInstance());
 if(o.nav){ const n=VA(K.nav,`Leading=${o.nav}`).createInstance(); setP(n,{Title:o.navTitle??'','Show title':!!o.navTitle,'Show action':!!o.action}); if(o.action) setP(n.findOne(x=>x.name==='icon'&&x.parent.name==='action'),{Glyph:o.action}); add(f,n); }
 if(o.title){ const t=setP(K.title.createInstance(),{Eyebrow:o.title.eyebrow??'','Show eyebrow':!!o.title.eyebrow,Title:o.title.title,Subtitle:o.title.subtitle??'','Show subtitle':!!o.title.subtitle}); add(f,t); }
 const body=V('content',20); add(f,body); bind(body,['paddingLeft','paddingRight'],'inset/screen'); body.paddingTop=o.title?0:8; body.paddingBottom=24;
 f.primaryAxisSizingMode='AUTO'; f.minHeight=852; if(o.fixed){f.primaryAxisSizingMode='FIXED'; f.resize(393,852);} return {f,body};};
const finish=(f,o={})=>{ if(o.tab){const tb=VA(K.tabbar,`Role=${o.tab[0]}`).createInstance(); f.appendChild(tb); tb.layoutPositioning='ABSOLUTE'; tb.x=0; tb.y=f.height-92; tb.constraints={horizontal:'STRETCH',vertical:'MAX'}; for(const t of tb.findAll(n=>n.type==='INSTANCE'&&n.name.startsWith('tab '))) t.swapComponent(VA(K.tab, t.name===`tab ${o.tab[1]}`?'Active=Yes':'Active=No'));} else {const hi=K.home.createInstance(); f.appendChild(hi); hi.layoutPositioning='ABSOLUTE'; hi.x=0; hi.y=f.height-34; hi.constraints={horizontal:'STRETCH',vertical:'MAX'};} return f;};
const section=async(name,frames)=>{const last=page.children.filter(n=>n.type==='SECTION').reduce((m,s)=>Math.max(m,s.y+s.height),-200); const sec=figma.createSection(); sec.name=name; sec.x=0; sec.y=last+200; sec.fills=[paint('bg/canvas',sec)]; let x=80; for(const fr of frames){sec.appendChild(fr); fr.x=x; fr.y=140; const l=await txt(fr.name.split(' / ').slice(1).join(' / '),'Heading','text/secondary'); sec.appendChild(l); l.x=x; l.y=100; x+=fr.width+80; for(const c of fr.children){ if(c.layoutPositioning!=='ABSOLUTE') continue; if(c.name==='C2 Home indicator') c.y=fr.height-34; else if(c.name==='C2 Tab bar') c.y=fr.height-92; else if(c.name==='Sheet') c.y=fr.height-c.height; else if(c.name.startsWith('scrim')) c.resize(fr.width,fr.height); }} const t=await txt(name,'Title 1'); sec.appendChild(t); t.x=80; t.y=8; for(const fr of frames){}  sec.resizeWithoutConstraints(Math.max(x,600),Math.max(...frames.map(f=>f.height))+220); return sec;};

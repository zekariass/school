// Prelude pasted at the top of every use_figma screen script (set PAGE first: const PAGE='2:146';).
// Helpers: variables by name, text styles, component instances by id (see figma-state.json), screen scaffold, sections.
const page=await figma.getNodeByIdAsync(PAGE); await figma.setCurrentPageAsync(page);
const colC=await figma.variables.getVariableCollectionByIdAsync('VariableCollectionId:2:76'); page.setExplicitVariableModeForCollection(colC,'2:2');
const ALLV=await figma.variables.getLocalVariablesAsync(); const VN=n=>{const v=ALLV.find(v=>v.name===n); if(!v) throw new Error('no var '+n); return v;};
const STY=await figma.getLocalTextStylesAsync(); const S=n=>STY.find(s=>s.name==='Latin/'+n).id;
for (const s of ['Regular','SemiBold','Bold','ExtraBold']) await figma.loadFontAsync({family:'Nunito',style:s});
await figma.loadFontAsync({family:'Material Symbols Rounded',style:'Regular'});
const paint=(k,node)=>{const v=VN(k); let c={r:.5,g:.5,b:.5}; try{const r=v.resolveForConsumer(node??page).value; if(r&&'r' in r) c={r:r.r,g:r.g,b:r.b};}catch(e){} return figma.variables.setBoundVariableForPaint({type:'SOLID',color:c},'color',v);};
const fill=(n,k)=>{n.fills=[paint(k,n)];};
const stroke=(n,k,w=1)=>{n.strokes=[paint(k,n)]; n.strokeWeight=w; n.strokeAlign='INSIDE';};
const bind=(n,f,k)=>{for(const x of [].concat(f)) n.setBoundVariable(x,VN(k));};
const rad=(n,k)=>bind(n,['topLeftRadius','topRightRadius','bottomLeftRadius','bottomRightRadius'],k);
const pad=(n,k)=>bind(n,['paddingLeft','paddingRight','paddingTop','paddingBottom'],k);
const txt=async(c,s,col)=>{const t=figma.createText(); await t.setTextStyleIdAsync(S(s)); t.characters=c; if(col) fill(t,col); return t;};
const wrap=t=>{t.layoutSizingHorizontal='FILL'; t.textAutoResize='HEIGHT'; return t;};
const gapOf=(f,g)=>{if(typeof g==='string') bind(f,'itemSpacing',g); else if(typeof g==='number') f.itemSpacing=g;};
const V=(name,g)=>{const f=figma.createAutoLayout('VERTICAL',{name}); f.fills=[]; gapOf(f,g); return f;};
const H=(name,g)=>{const f=figma.createAutoLayout('HORIZONTAL',{name}); f.fills=[]; gapOf(f,g); f.counterAxisAlignItems='CENTER'; return f;};
const add=(p,n,fw=true)=>{p.appendChild(n); if(fw&&'layoutSizingHorizontal' in n) n.layoutSizingHorizontal='FILL'; return n;};
const T=async(p,c,s,col)=>wrap(add(p,await txt(c,s,col)));
const G=async id=>figma.getNodeByIdAsync(id);
const C={status:await G('6:20'),home:await G('6:29'),stack:await G('6:69'),band:await G('6:45'),tabbar:await G('6:192'),icon:await G('3:13'),button:await G('3:53'),field:await G('3:77'),seg:await G('3:112'),chip:await G('3:120'),badge:await G('3:124'),pill:await G('3:138'),avatar:await G('4:14'),row:await G('4:41'),entry:await G('4:51'),tile:await G('4:87'),classCard:await G('4:91'),empty:await G('6:193'),problem:await G('6:204'),slots:await G('6:268'),alert:await G('18:148'),notice:await G('8:138'),offline:await G('14:113'),points:await G('14:156'),cat:await G('18:149'),hb:await G('6:41')};
const VA=(set,n)=>{const v=set.children.find(c=>c.name===n); if(!v) throw new Error('no variant '+n+' in '+set.name); return v;};
const setP=(inst,obj)=>{const keys=Object.keys(inst.componentProperties); const m={}; for(const[p,v] of Object.entries(obj)){const k=keys.find(k=>k.split('#')[0]===p); if(!k) throw new Error('no prop '+p+' on '+inst.name); m[k]=v;} inst.setProperties(m); return inst;};
const btn=(v,s,l)=>setP(VA(C.button,`Variant=${v}, State=${s}`).createInstance(),{Label:l});
const icon=(g,s,col)=>{const i=VA(C.icon,`Size=${s}`).createInstance(); setP(i,{Glyph:g}); if(col){const t=i.findOne(n=>n.type==='TEXT'); t.fills=[paint(col,t)];} i.name='icon'; return i;};
const glyph=(inst,g)=>setP(inst.findOne(n=>n.type==='INSTANCE'&&n.mainComponent?.parent?.name==='Icon'),{Glyph:g});
const card=(name,g='space/3')=>{const f=V(name,g); fill(f,'card'); stroke(f,'surface/card-border'); rad(f,'radius/2xl'); pad(f,'space/5'); const e={type:'DROP_SHADOW',color:{r:0,g:0,b:0,a:1},offset:{x:0,y:4},radius:12,spread:0,visible:true,blendMode:'NORMAL'}; f.effects=[figma.variables.setBoundVariableForEffect({...e,offset:{x:0,y:1},radius:2},'color',VN('surface/card-shadow')),figma.variables.setBoundVariableForEffect(e,'color',VN('surface/card-shadow'))]; return f;};
const tint=(f,k,o)=>{const r=figma.createRectangle(); r.name='tint'; r.fills=[paint(k,f)]; r.opacity=o; f.clipsContent=true; f.insertChild(0,r); r.layoutPositioning='ABSOLUTE'; r.x=0;r.y=0; r.resize(Math.max(f.width,1),Math.max(f.height,1)); r.constraints={horizontal:'STRETCH',vertical:'STRETCH'};};
const band=(title,g,sub)=>{const b=C.band.createInstance(); setP(b,{Title:title,Subtitle:sub??'','Show subtitle':!!sub}); setP(b.findOne(n=>n.name==='icon'),{Glyph:g}); return b;};
const entry=(t,b,g)=>{const e=C.entry.createInstance(); setP(e,{Title:t,Body:b}); setP(e.findOne(n=>n.name==='icon'),{Glyph:g}); return e;};
const emptyI=(g,t,b,a)=>{const e=C.empty.createInstance(); setP(e,{Title:t,Body:b,'Show action':!!a}); setP(e.findOne(n=>n.name==='icon'),{Glyph:g}); if(a) setP(e.findOne(n=>n.name==='action'),{Label:a}); return e;};
const problemI=(t,b,retry=true)=>setP(C.problem.createInstance(),{Title:t,Body:b,'Show retry':retry});
const chipI=(l,sel)=>setP(VA(C.chip,`Selected=${sel}`).createInstance(),{Label:l});
const pillI=(l,tone)=>setP(VA(C.pill,`Tone=${tone}`).createInstance(),{Label:l});
const fieldI=(st,l,v,h)=>setP(VA(C.field,`State=${st}`).createInstance(),{Label:l,Value:v??'',Helper:h??'','Show helper':!!h});
const rowI=(lead,t,s,chev=true)=>setP(VA(C.row,`Leading=${lead}`).createInstance(),{Title:t,Subtitle:s??'','Show subtitle':!!s,'Show chevron':chev});
const avatarI=(size,ini,col)=>{const a=setP(VA(C.avatar,`Size=${size}`).createInstance(),{Initials:ini}); if(col) a.fills=[paint(col,a)]; return a;};
const wrapRow=(name,g='space/2')=>{const f=H(name,g); f.layoutWrap='WRAP'; gapOf(f,g); if(typeof g==='string') bind(f,'counterAxisSpacing',g); else f.counterAxisSpacing=g; f.counterAxisAlignItems='MIN'; return f;};
// screen scaffold: o = {header, action, tab:['Teacher','Classes'], fixed, w, bleed}
const screen=async(name,o={})=>{const f=figma.createAutoLayout('VERTICAL',{name}); f.resize(o.w??393,852); f.counterAxisSizingMode='FIXED'; f.clipsContent=true; fill(f,'background'); f.paddingBottom=o.tab?83:34; add(f,C.status.createInstance()); if(o.header) add(f,setP(C.stack.createInstance(),{Title:o.header,'Show action':!!o.action})); const body=V('content','space/4'); add(f,body); if(!o.bleed){bind(body,['paddingLeft','paddingRight'],'space/5'); bind(body,['paddingTop','paddingBottom'],'space/4');} if(o.fixed){f.primaryAxisSizingMode='FIXED'; f.resize(o.w??393,852);} else {f.primaryAxisSizingMode='AUTO'; f.minHeight=852;} return {f,body};};
const finish=(f,o={})=>{ if(o.tab){const tb=VA(C.tabbar,`Role=${o.tab[0]}`).createInstance(); f.appendChild(tb); tb.layoutPositioning='ABSOLUTE'; tb.x=0; tb.y=f.height-83; tb.constraints={horizontal:'STRETCH',vertical:'MAX'}; for(const t of tb.findAll(n=>n.type==='INSTANCE'&&n.name.startsWith('tab '))) t.setProperties({Active:t.name===`tab ${o.tab[1]}`?'Yes':'No'});} else {const hi=C.home.createInstance(); f.appendChild(hi); hi.layoutPositioning='ABSOLUTE'; hi.x=0; hi.y=f.height-34; hi.constraints={horizontal:'STRETCH',vertical:'MAX'};} return f;};
const scrim=f=>{const s=figma.createRectangle(); s.name='scrim (foreground 40%)'; f.appendChild(s); s.layoutPositioning='ABSOLUTE'; s.resize(f.width,f.height); s.x=0; s.y=0; fill(s,'foreground'); s.opacity=0.4; s.constraints={horizontal:'STRETCH',vertical:'STRETCH'}; return s;};
const sheet=async(f,title)=>{scrim(f); const sh=V('Sheet','space/3'); f.appendChild(sh); sh.layoutPositioning='ABSOLUTE'; sh.resize(f.width,10); sh.counterAxisSizingMode='FIXED'; sh.primaryAxisSizingMode='AUTO'; fill(sh,'background'); for(const k of ['topLeftRadius','topRightRadius']) sh.setBoundVariable(k,VN('radius/2xl')); bind(sh,'paddingTop','space/3'); sh.paddingBottom=34; sh.counterAxisAlignItems='CENTER'; const gr=figma.createRectangle(); gr.name='grabber'; gr.resize(44,5); gr.cornerRadius=3; fill(gr,'border'); sh.appendChild(gr); const content=V('content','space/4'); add(sh,content); bind(content,['paddingLeft','paddingRight'],'space/5'); bind(content,'paddingBottom','space/3'); if(title) await T(content,title,'Heading','foreground'); return content;};
const alertOver=(f,kind,props)=>{scrim(f); const a=setP(VA(C.alert,`Action=${kind}`).createInstance(),props); f.appendChild(a); a.layoutPositioning='ABSOLUTE'; a.x=(f.width-270)/2; a.y=(852-a.height)/2; return a;};
const spinner=(body)=>{const s=V('loading','space/2'); s.counterAxisAlignItems='CENTER'; s.paddingTop=120; add(body,s); s.appendChild(icon('progress_activity',32,'primary')); return s;};
// sections stack vertically on the page; frames side by side with a label above each
const section=async(name,frames)=>{const last=page.children.filter(n=>n.type==='SECTION').reduce((m,s)=>Math.max(m,s.y+s.height),-200); const sec=figma.createSection(); sec.name=name; sec.x=0; sec.y=last+200; sec.fills=[paint('background',sec)]; let x=80; for(const fr of frames){sec.appendChild(fr); fr.x=x; fr.y=120; const l=await txt(fr.name.split(' / ').slice(1).join(' / '),'Heading','foreground'); sec.appendChild(l); l.x=x; l.y=60; x+=fr.width+80; for(const c of fr.children){ if(c.layoutPositioning!=='ABSOLUTE') continue; if(c.name==='Home indicator') c.y=fr.height-34; else if(c.name==='Tab bar') c.y=fr.height-83; else if(c.name==='Sheet') c.y=fr.height-c.height; else if(c.name.startsWith('scrim')) c.resize(fr.width,fr.height); }} sec.resizeWithoutConstraints(Math.max(x,600),Math.max(...frames.map(f=>f.height))+200); return sec;};

const fs=require('node:fs'),vm=require('node:vm'),assert=require('node:assert/strict');
function env(path){
 const nodes=new Map(),dialogs=[];
 function make(tag){return {tag,children:[],style:{},hidden:false,textContent:'',value:'',className:'',dataset:{},append(...v){this.children.push(...v)},replaceChildren(...v){this.children=v},setAttribute(){},showModal(){dialogs.push(this)},close(){this.onclose?.()},remove(){},after(){}}}
 const get=id=>{if(!nodes.has(id))nodes.set(id,make(id));return nodes.get(id)};
 const storage={getItem(){return ''},setItem(){}};
 const context=vm.createContext({document:{createElement:make,createTextNode:text=>({...make("text"),textContent:text}),querySelectorAll(){return []},getElementById:get,body:make('body'),addEventListener(){},removeEventListener(){},execCommand(){return true}},localStorage:storage,sessionStorage:storage,location:{search:''},URLSearchParams,Date,console,setInterval(){},setTimeout(){},navigator:{},window:{isSecureContext:false,addEventListener(){}}});
 let code=fs.readFileSync(path,'utf8').match(/<script>([\s\S]*?)<\/script>/)[1];
 // Execute definitions and event bindings, but not initial network load.
 if(path.endsWith('calendar.html'))code=code.replace(/;list\(\);\s*$/,';');
 vm.runInContext(code,context);
 return {context,get,dialogs};
}
function find(n,text){if(n.textContent===text)return n;for(const c of n.children||[]){const r=find(c,text);if(r)return r}}
(async()=>{
 const a=env('server/index.html');
 a.get('drawer').hidden=true;a.get('drawerBackdrop').hidden=true;
 a.get('menu').onclick();assert.equal(a.get('drawer').hidden,false);assert.equal(a.get('drawerBackdrop').hidden,false);
 a.get('drawerBackdrop').onclick();assert.equal(a.get('drawer').hidden,true);assert.equal(a.get('drawerBackdrop').hidden,true);
 a.get('menu').onclick();a.get('menu').onclick();assert.equal(a.get('drawer').hidden,true);
 const raw=' # 공부\n\n'+String.fromCharCode(92)+'frac{a}{b}\n  ',now=Math.floor(Date.now()/1000);
 a.context.sample={id:'block1',source:'block',title:'전공 공부',theme:'공부',start:now-60,end:now+600,description:raw};
 vm.runInContext('items=[sample];render()',a.context);
 const title=find(a.get('agenda'),'전공 공부');assert.ok(title);title.onclick();assert.equal(a.dialogs.at(-1).children[2].textContent,raw);
 a.get('currentDescription').onclick();assert.equal(a.dialogs.at(-1).children[2].textContent,raw);
 assert.ok(!find(a.get('agenda'),'설명 보기 / 전체 복사'));assert.ok(find(a.dialogs.at(-1),'수정'));
 vm.runInContext("items=[{...sample,description:''}];render()",a.context);assert.ok(!find(a.get('agenda'),'일정 상세 · 설명 없음'));a.get('currentDescription').onclick();assert.equal(a.dialogs.at(-1).children[2].textContent,'등록된 설명이 없습니다.');
 const b=env('server/calendar.html');
 b.context.sample={id:'block1',source:'block',title:'전공 공부',theme:'공부',start:now-60,end:now+600,has_description:true};
 b.context.raw=raw;
 vm.runInContext("selected='2026-12-07';days=[{day:selected,items:[sample],count:1}];api=async()=>({...sample,description:raw});render()",b.context);
 const chip=find(b.get('grid'),'전공 공부 ▤');assert.ok(chip);await chip.onclick({stopPropagation(){}});await Promise.resolve();assert.equal(b.dialogs.at(-1).children[2].textContent,raw);
 assert.ok(!find(b.get('details'),'설명 보기 / 전체 복사'));const detail=find(b.get('details'),'전공 공부');assert.ok(detail);await detail.onclick();await Promise.resolve();assert.equal(b.dialogs.at(-1).children[2].textContent,raw);
 assert.ok(find(b.dialogs.at(-1),'수정'));
 b.context.lifeRows=[{id:'t1',source:'task',title:'과제 제출',theme:'할 일',all_day:true,completed:false,day:'2026-12-07'},{id:'care',source:'routine',title:'세면',theme:'루틴',all_day:true,day:'2026-12-07',due_count:2,done_count:1,skipped_count:0,routine_group:'care'}];
 vm.runInContext("days[0].life_items=lifeRows;render()",b.context);
 assert.ok(find(b.get('details'),' 과제 제출'));assert.ok(find(b.get('details'),'세면 · 미완료 2개 · 완료 1개'));assert.ok(find(b.get('grid'),'할 일 1 · 루틴 1'));
 vm.runInContext("visible[1]=false;render()",b.context);
 assert.equal(find(b.get('details'),' 과제 제출'),undefined);assert.ok(find(b.get('details'),'세면 · 미완료 2개 · 완료 1개'));
 console.log('Web detail actions, raw text, combined calendar and filters: OK');
})().catch(e=>{console.error(e);process.exitCode=1});

const fs=require('node:fs'),vm=require('node:vm'),assert=require('node:assert/strict');
// Minimal DOM fixture exercising the actual plan page script without a server.
const nodes=new Map(),dialogs=[];
function make(tag){
 const listeners={};
 const n={tag,children:[],style:{},hidden:false,textContent:'',value:'',className:'',dataset:{},checked:false,disabled:false,parent:null,
 append(...children){for(const c of children){c.parent=this;this.children.push(c)}},
 prepend(c){c.parent=this;this.children.unshift(c)},
 replaceChildren(...children){this.children=[];this.append(...children)},
 setAttribute(){},addEventListener(name,fn){(listeners[name]??=[]).push(fn)},
 dispatchEvent(event){for(const cb of listeners[event.type]||[])cb({target:this});if(event.bubbles){let p=this;while(p){p['on'+event.type]?.({target:this});p=p.parent}}},
 querySelectorAll(selector){const terms=selector.split(',').map(x=>x.trim()),found=[];function visit(elem){for(const c of elem.children){if(terms.some(t=>t.startsWith('.')?c.classList.contains(t.slice(1)):c.tag===t))found.push(c);visit(c)}}visit(this);return found},
 querySelector(selector){return this.querySelectorAll(selector)[0]||null},
 showModal(){dialogs.push(this)},close(){this.onclose?.()},remove(){if(this.parent)this.parent.children=this.parent.children.filter(c=>c!==this)},after(){}};
 n.classList={contains(t){return n.className.split(' ').includes(t)}};
 return n;
}
const get=id=>{if(!nodes.has(id))nodes.set(id,make('div'));return nodes.get(id)};
const storage={getItem(){return ''},setItem(){},removeItem(){}};
const ctx=vm.createContext({document:{createElement:make,getElementById:get,body:make('body')},localStorage:storage,sessionStorage:storage,location:{search:''},URLSearchParams,Date,console,confirm:()=>true,Event:class{constructor(type,opts){this.type=type;this.bubbles=opts?.bubbles}}});
const js=fs.readFileSync('server/plans.html','utf8').match(/<script>([\s\S]*?)<\/script>/)[1];
vm.runInContext(js,ctx);
const run=code=>vm.runInContext(code,ctx);
function find(n,text){if(n.textContent===text)return n;for(const c of n.children){const r=find(c,text);if(r)return r}}
(async()=>{
 const base={day:'2027-01-02',revision:'rev1',items:[],confirmed:false,coverage:0,gaps:[],exception:''};
 ctx.plan=base;
 run("key='test';render(plan)");
 ctx.mock={items:[{id:'new',title:'야간 수면',start:1380,end:1800,kind:'normal',completed:false}],fixed:[],conflicts:[],conflict_count:0,coverage:60,duplicates:[],rejected:[]};
 run("api=async(path,payload)=>{if(path==='plans/preview'){if(payload.mode==='text')return mock;return {...mock,items:[]}};if(path==='plans'){if(payload){lastSaved=payload;return {...plan,items:payload.items,revision:'rev2'}};return {today:{confirmed:false},tomorrow:{confirmed:false}}}throw Error(path)}");
 ctx.lastSaved=null;
 await run("preview('text',{text:'23:00-06:00 야간 수면'})");
 find(dialogs.at(-1),'초안에 추가').onclick();
 assert.equal(get('items').children.length,1);
 assert.equal(run('readRows()[0].end'),1800);
 get('selectAll').onclick();get('shiftMinutes').value='15';get('shift').onclick();
 assert.equal(run('readRows()[0].start'),1395);
 assert.equal(run('readRows()[0].end'),1815);
 run("row({id:'free1',title:'자유',start:1200,end:1440,kind:'free'});dirty=true");
 assert.equal(run("readRows().find(x=>x.id==='free1').kind"),'free');
 assert.equal(run("readRows().find(x=>x.id==='free1').end"),1440);
 await run('save(false)');
 assert.equal(ctx.lastSaved.revision,'rev1');
 assert.equal(ctx.lastSaved.items.length,2);
 assert.equal(run('revision'),'rev2');
 run("api=async(path,payload)=>{if(path==='plans/preview')return {...mock,items:[]};throw Error('HTTP 409')}");
 await run('save(false)');
 assert.equal(get('items').children.length,2);
 assert.ok(get('msg').textContent.includes('409'));
 console.log('Web plan editor: preview/apply, overnight, selected shift, free preservation and revision rejection OK');
})().catch(e=>{console.error(e);process.exitCode=1});

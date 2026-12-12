const STYLE_NAMES = ["material", "liquid", "flat", "depth"];
const stack = [];
const $ = (tag, cls, parent) => { const n=document.createElement(tag); if(cls)n.className=cls; (parent||document.body).append(n); return n; };
const asNode = (value) => value instanceof Node ? value : document.createTextNode(String(value ?? ""));
function lockScroll(){ document.documentElement.dataset.uiScrollLock="true"; }
function unlockScroll(){ if(!stack.length) delete document.documentElement.dataset.uiScrollLock; }
function registerLayer(layer){ stack.push(layer); lockScroll(); return layer; }
function unregisterLayer(layer){ const i=stack.indexOf(layer); if(i>=0)stack.splice(i,1); unlockScroll(); }
function makeOverlay(kind, opts={}){
 const overlay=$("div","ui-layer ui-layer--"+kind); overlay.dataset.uiLayer=kind;
 const panel=$("section","ui-layer__panel ui-"+kind,overlay);
 panel.tabIndex=-1; panel.setAttribute("role",opts.role||"dialog");
 if(opts.modal!==false)panel.setAttribute("aria-modal","true");
 if(opts.label)panel.setAttribute("aria-label",opts.label);
 const previous=document.activeElement;
 const layer={overlay,panel,previous,closed:false,close:null};
 const close=(value=false)=>{if(layer.closed)return;layer.closed=true;overlay.dataset.state="closing";panel.addEventListener("animationend",()=>overlay.remove(),{once:true});window.setTimeout(()=>overlay.remove(),260);unregisterLayer(layer);previous?.focus?.();opts.onClose?.(value);layer.resolve?.(value);};
 layer.close=close;
 overlay.addEventListener("pointerdown",e=>{if(e.target===overlay&&opts.closeOnBackdrop!==false)close(false);});
 panel.addEventListener("keydown",e=>{if(e.key==="Escape"&&opts.closeOnEscape!==false){e.stopPropagation();close(false);} if(e.key==="Tab"){const items=[...panel.querySelectorAll('a[href],button:not(:disabled),input:not(:disabled),select:not(:disabled),textarea:not(:disabled),[tabindex]:not([tabindex="-1"])')].filter(x=>!x.hidden);if(!items.length){e.preventDefault();panel.focus();return;}const first=items[0],last=items[items.length-1];if(e.shiftKey&&document.activeElement===first){e.preventDefault();last.focus();}else if(!e.shiftKey&&document.activeElement===last){e.preventDefault();first.focus();}}});
 registerLayer(layer);requestAnimationFrame(()=>{(panel.querySelector("[autofocus]")||panel.querySelector("button,input,select,textarea,[tabindex]")||panel).focus();});
 return layer;
}
export function notify(message,{type="info",title="",duration=3600,action,position="top-end"}={}){
 let region=document.querySelector('.ui-notice-region[data-position="'+position+'"]');
 if(!region){region=$("div","ui-notice-region");region.dataset.position=position;region.setAttribute("aria-live",type==="error"?"assertive":"polite");}
 const item=$("article","ui-notice",region);item.dataset.type=type;
 const mark=$("span","ui-notice__mark",item);mark.textContent=({success:"✓",error:"!",warning:"⚠",info:"i"})[type]||"i";
 const copy=$("div","ui-notice__copy",item);if(title){const strong=$("strong","",copy);strong.textContent=title;}
 const body=$("div","",copy);body.textContent=String(message);
 if(action?.label){const btn=$("button","ui-notice__action",item);btn.type="button";btn.textContent=action.label;btn.onclick=()=>{action.onClick?.();item.remove();};}
 const close=$("button","ui-notice__close",item);close.type="button";close.setAttribute("aria-label","关闭提示");close.textContent="×";close.onclick=()=>item.remove();
 let timer=duration>0?window.setTimeout(()=>{item.dataset.state="closing";window.setTimeout(()=>item.remove(),220);},duration):null;
 item.addEventListener("pointerenter",()=>{if(timer)clearTimeout(timer);});item.addEventListener("pointerleave",()=>{if(duration>0)timer=setTimeout(()=>item.remove(),duration);});
 return {element:item,close:()=>{if(timer)clearTimeout(timer);item.remove();}};
}
export function banner(message,{type="info",title="",dismissible=true,container=document.body}={}){
 const el=$("aside","ui-banner",container);el.dataset.type=type;const text=$("div","ui-banner__text",el);if(title){const b=$("strong","",text);b.textContent=title+" ";}text.append(asNode(message));
 if(dismissible){const b=$("button","ui-banner__close",el);b.type="button";b.textContent="×";b.setAttribute("aria-label","关闭");b.onclick=()=>el.remove();}
 return {element:el,close:()=>el.remove()};
}
export function alertBox({title="提示",content="",type="info",actions=[],closeOnBackdrop=true}={}){
 const layer=makeOverlay("alert",{label:title,closeOnBackdrop});const head=$("header","ui-layer__head",layer.panel);const h=$("h2","",head);h.textContent=title;
 const x=$("button","ui-layer__x",head);x.type="button";x.textContent="×";x.setAttribute("aria-label","关闭");x.onclick=()=>layer.close(false);
 const body=$("div","ui-layer__body",layer.panel);body.dataset.type=type;body.append(asNode(content));
 const foot=$("footer","ui-layer__foot",layer.panel);let resolve;layer.result=new Promise(r=>resolve=r);layer.resolve=resolve;
 for(const a of actions){const b=$("button","ui-button",foot);b.type="button";b.textContent=a.label;b.dataset.variant=a.variant||"primary";b.onclick=async()=>{b.disabled=true;try{const v=await a.onClick?.();if(a.closeValue!==undefined)layer.close(a.closeValue);else if(v!==false)layer.close(v??true);}finally{b.disabled=false;}};}
 if(!actions.length){const b=$("button","ui-button",foot);b.textContent="知道了";b.onclick=()=>layer.close(true);}
 return {...layer,result:layer.result};
}
export function modal({title="弹窗",content="",size="md",actions=[],...opts}={}){
 const layer=makeOverlay("modal",{label:title,...opts});layer.panel.dataset.size=size;
 const head=$("header","ui-layer__head",layer.panel);const h=$("h2","",head);h.textContent=title;
 const x=$("button","ui-layer__x",head);x.type="button";x.textContent="×";x.setAttribute("aria-label","关闭");x.onclick=()=>layer.close(false);
 const body=$("div","ui-layer__body",layer.panel);body.append(asNode(content));
 const foot=$("footer","ui-layer__foot",layer.panel);let resolve;layer.result=new Promise(r=>resolve=r);layer.resolve=resolve;
 for(const a of actions){const b=$("button","ui-button",foot);b.type="button";b.textContent=a.label;b.dataset.variant=a.variant||"primary";b.onclick=async()=>{b.disabled=true;try{const v=await a.onClick?.();if(v!==false)layer.close(v??true);}finally{b.disabled=false;}};}
 return {...layer,result:layer.result};
}
export function confirm(message,{title="请确认",confirmText="确认",cancelText="取消",danger=false}={}){
 return modal({title,content:message,actions:[{label:cancelText,variant:"secondary",closeValue:false},{label:confirmText,variant:danger?"danger":"primary",onClick:()=>true}]});
}
export function sidebar({title="侧边栏",content="",side="right",width="min(420px,92vw)",...opts}={}){
 const layer=makeOverlay("sidebar",{label:title,...opts});layer.panel.dataset.side=side;layer.panel.style.setProperty("--ui-sidebar-width",width);
 const head=$("header","ui-layer__head",layer.panel);const h=$("h2","",head);h.textContent=title;
 const x=$("button","ui-layer__x",head);x.type="button";x.textContent="×";x.setAttribute("aria-label","关闭");x.onclick=()=>layer.close(false);
 const body=$("div","ui-layer__body",layer.panel);body.append(asNode(content));return layer;
}
export function tooltip(anchor,content,{placement="top",delay=350}={}){
 let tip=null,timer;const show=()=>{if(tip)return;tip=$("div","ui-tooltip-bubble");tip.setAttribute("role","tooltip");tip.textContent=String(content);const r=anchor.getBoundingClientRect(),b=tip.getBoundingClientRect(),gap=9;let top=r.top-b.height-gap,left=r.left+(r.width-b.width)/2;if(placement==="bottom")top=r.bottom+gap;if(placement==="left"){top=r.top+(r.height-b.height)/2;left=r.left-b.width-gap;}if(placement==="right"){top=r.top+(r.height-b.height)/2;left=r.right+gap;}tip.style.top=Math.max(8,Math.min(innerHeight-b.height-8,top))+"px";tip.style.left=Math.max(8,Math.min(innerWidth-b.width-8,left))+"px";anchor.setAttribute("aria-describedby","ui-tooltip");tip.id="ui-tooltip";};
 const hide=()=>{clearTimeout(timer);tip?.remove();tip=null;anchor.removeAttribute("aria-describedby");};
 const enter=()=>{timer=setTimeout(show,delay);},leave=hide;anchor.addEventListener("pointerenter",enter);anchor.addEventListener("pointerleave",leave);anchor.addEventListener("focus",show);anchor.addEventListener("blur",hide);
 return {show,close:hide,destroy(){hide();anchor.removeEventListener("pointerenter",enter);anchor.removeEventListener("pointerleave",leave);anchor.removeEventListener("focus",show);anchor.removeEventListener("blur",hide);}};
}
export function animate(element,name="fade-in",{duration=280,easing="cubic-bezier(.2,.8,.2,1)",fill="both"}={}){
 const frames={ "fade-in":[{opacity:0,transform:"translateY(8px)"},{opacity:1,transform:"none"}],"fade-up":[{opacity:0,transform:"translateY(18px)"},{opacity:1,transform:"none"}],"scale-in":[{opacity:0,transform:"scale(.94)"},{opacity:1,transform:"scale(1)"}],"slide-left":[{opacity:0,transform:"translateX(22px)"},{opacity:1,transform:"none"}],"slide-right":[{opacity:0,transform:"translateX(-22px)"},{opacity:1,transform:"none"}],"pulse":[{transform:"scale(1)"},{transform:"scale(1.04)"},{transform:"scale(1)"}],"shake":[{transform:"translateX(0)"},{transform:"translateX(-5px)"},{transform:"translateX(5px)"},{transform:"translateX(0)"}],"float":[{transform:"translateY(0)"},{transform:"translateY(-7px)"},{transform:"translateY(0)"}]};
 if(!element?.animate||!frames[name])throw new TypeError("Unknown animation: "+name);if(matchMedia("(prefers-reduced-motion: reduce)").matches)return {finished:Promise.resolve(),cancel(){}};return element.animate(frames[name],{duration,easing,fill});
}
export function revealOnScroll(selector="[data-ui-reveal]",{root=document,threshold=.12}={}){
 const items=[...root.querySelectorAll(selector)];if(!("IntersectionObserver" in window)){items.forEach(x=>x.dataset.revealed="true");return {destroy(){}};}
 const observer=new IntersectionObserver(entries=>entries.forEach(e=>{if(e.isIntersecting){e.target.dataset.revealed="true";observer.unobserve(e.target);}}),{threshold});items.forEach(x=>observer.observe(x));return {destroy:()=>observer.disconnect()};
}
export function closeAllLayers(){[...stack].reverse().forEach(x=>x.close(false));}
export const OVERLAY_STYLE_NAMES=STYLE_NAMES;

const STYLE_NAMES = ["material", "liquid", "flat", "depth"];
const layerStack = [];
const noticeQueues = new Map();
const $ = (tag, cls, parent=document.body) => { const node=document.createElement(tag); if(cls) node.className=cls; parent.append(node); return node; };
const toNode = value => value instanceof Node ? value : document.createTextNode(String(value ?? ""));
const prefersReducedMotion = () => typeof matchMedia==="function" && matchMedia("(prefers-reduced-motion: reduce)").matches;

function lockScroll(){
 if(layerStack.length===1){document.documentElement.dataset.uiScrollLock="true";document.body.dataset.uiScrollLock="true";}
}
function unlockScroll(){
 if(!layerStack.length){delete document.documentElement.dataset.uiScrollLock;delete document.body.dataset.uiScrollLock;}
}
function focusables(panel){
 return [...panel.querySelectorAll('a[href],button:not(:disabled),input:not(:disabled),select:not(:disabled),textarea:not(:disabled),[tabindex]:not([tabindex="-1"])')]
  .filter(node=>!node.hidden && node.getAttribute("aria-hidden")!=="true" && node.getClientRects().length);
}
function registerLayer(layer){
 layerStack.push(layer);lockScroll();
 layer.onFocus=e=>{
  if(layerStack[layerStack.length-1]!==layer || layer.closed || layer.panel.contains(e.target))return;
  (focusables(layer.panel)[0]||layer.panel).focus({preventScroll:true});
 };
 document.addEventListener("focusin",layer.onFocus,true);
 return layer;
}
function unregisterLayer(layer){
 const i=layerStack.indexOf(layer);if(i>=0)layerStack.splice(i,1);
 document.removeEventListener("focusin",layer.onFocus,true);unlockScroll();
 const top=layerStack[layerStack.length-1];if(top&&!top.closed)(focusables(top.panel)[0]||top.panel).focus({preventScroll:true});
}
function createLayer(kind,opts={}){
 const overlay=$("div","ui-layer ui-layer--"+kind);overlay.dataset.uiLayer=kind;
 const panel=$("section","ui-layer__panel ui-"+kind,overlay);panel.tabIndex=-1;
 panel.setAttribute("role",opts.role||"dialog");
 if(opts.modal!==false)panel.setAttribute("aria-modal","true");
 if(opts.label)panel.setAttribute("aria-label",opts.label);
 if(opts.labelledBy)panel.setAttribute("aria-labelledby",opts.labelledBy);
 const previous=document.activeElement;
 const layer={overlay,panel,previous,closed:false,resolve:null,onFocus:null};
 layer.close=value=>{
  if(layer.closed)return;layer.closed=true;unregisterLayer(layer);
  opts.onClose?.(value);
  layer.resolve?.(value);
  if(prefersReducedMotion()){overlay.remove();previous?.focus?.({preventScroll:true});return;}
  overlay.dataset.state="closing";
  const remove=()=>overlay.remove();
  panel.addEventListener("animationend",remove,{once:true});
  window.setTimeout(remove,280);
  previous?.focus?.({preventScroll:true});
 };
 overlay.addEventListener("pointerdown",e=>{if(e.target===overlay&&opts.closeOnBackdrop!==false)layer.close(false);});
 panel.addEventListener("keydown",e=>{
  if(e.key==="Escape"&&opts.closeOnEscape!==false){e.stopPropagation();layer.close(false);return;}
  if(e.key==="Tab"){
   const items=focusables(panel),first=items[0],last=items[items.length-1];
   if(!first){e.preventDefault();panel.focus();return;}
   if(e.shiftKey&&(document.activeElement===first||!panel.contains(document.activeElement))){e.preventDefault();last.focus();}
   else if(!e.shiftKey&&(document.activeElement===last||!panel.contains(document.activeElement))){e.preventDefault();first.focus();}
  }
 });
 registerLayer(layer);
 requestAnimationFrame(()=>{if(!layer.closed)(panel.querySelector("[autofocus]")||focusables(panel)[0]||panel).focus({preventScroll:true});});
 return layer;
}
function addHeader(layer,title,closeLabel="关闭"){
 const head=$("header","ui-layer__head",layer.panel);
 const heading=$("h2","",head);heading.textContent=title;
 const id="ui-layer-title-"+Math.random().toString(36).slice(2);heading.id=id;layer.panel.setAttribute("aria-labelledby",id);
 const close=$("button","ui-layer__x",head);close.type="button";close.textContent="×";close.setAttribute("aria-label",closeLabel);close.onclick=()=>layer.close(false);
 return head;
}
function addActions(layer,actions=[],defaultLabel){
 const foot=$("footer","ui-layer__foot",layer.panel);
 for(const action of actions){
  const button=$("button","ui-button",foot);button.type="button";button.textContent=action.label||"确定";button.dataset.variant=action.variant||"primary";
  button.onclick=async()=>{if(button.disabled)return;button.disabled=true;button.setAttribute("aria-busy","true");
   try{const value=await action.onClick?.();if(action.closeValue!==undefined)layer.close(action.closeValue);else if(value!==false)layer.close(value??true);}
   catch(error){action.onError?.(error);if(!action.onError)throw error;}
   finally{button.disabled=false;button.removeAttribute("aria-busy");}
  };
 }
 if(!actions.length&&defaultLabel){const button=$("button","ui-button",foot);button.type="button";button.textContent=defaultLabel;button.onclick=()=>layer.close(true);}
 return foot;
}
export function notify(message,{type="info",title="",duration=3600,action,position="top-end",maxVisible=4}={}){
 const key=position;let state=noticeQueues.get(key);
 if(!state){let region=document.querySelector('.ui-notice-region[data-position="'+position+'"]');if(!region){region=$("div","ui-notice-region");region.dataset.position=position;region.setAttribute("aria-live","polite");region.setAttribute("aria-relevant","additions");}
  state={region,active:new Set(),queue:[]};noticeQueues.set(key,state);}
 let closeItem;
 const entry={show:()=>{
  const item=$("article","ui-notice",state.region);item.dataset.type=type;item.setAttribute("role",type==="error"?"alert":"status");state.active.add(item);
  const mark=$("span","ui-notice__mark",item);mark.setAttribute("aria-hidden","true");mark.textContent=({success:"✓",error:"!",warning:"⚠",info:"i"})[type]||"i";
  const copy=$("div","ui-notice__copy",item);if(title){const strong=$("strong","",copy);strong.textContent=title;}
  const body=$("div","",copy);body.textContent=String(message);
  if(action?.label){const btn=$("button","ui-notice__action",item);btn.type="button";btn.textContent=action.label;btn.onclick=()=>{action.onClick?.();closeItem();};}
  const close=$("button","ui-notice__close",item);close.type="button";close.setAttribute("aria-label","关闭提示");close.textContent="×";close.onclick=closeItem;
  let timer=null,remaining=Math.max(0,duration),started=0;
  const stop=()=>{if(timer){clearTimeout(timer);timer=null;remaining=Math.max(0,remaining-(Date.now()-started));}};
  const start=()=>{if(duration<=0||timer)return;started=Date.now();timer=setTimeout(closeItem,remaining);};
  item.addEventListener("pointerenter",stop);item.addEventListener("pointerleave",start);item.addEventListener("focusin",stop);item.addEventListener("focusout",start);
  closeItem=()=>{if(!state.active.has(item))return;stop();state.active.delete(item);item.dataset.state="closing";
   const remove=()=>{item.remove();const next=state.queue.shift();if(next)next.show();if(!state.active.size&&!state.queue.length){state.region.remove();noticeQueues.delete(key);}};
   if(prefersReducedMotion()){remove();return;}item.addEventListener("animationend",remove,{once:true});setTimeout(remove,240);
  };
  start();return item;
 }};
 const handle={element:null,close:()=>{if(handle.element){closeItem();}else{const i=state.queue.indexOf(entry);if(i>=0)state.queue.splice(i,1);}}};
 if(state.active.size<Math.max(1,maxVisible)){handle.element=entry.show();}else state.queue.push(entry);
 return handle;
}
export function banner(message,{type="info",title="",dismissible=true,container=document.body,action}={}){
 const element=$("aside","ui-banner",container);element.dataset.type=type;element.setAttribute("role",type==="error"?"alert":"status");
 const copy=$("div","ui-banner__text",element);if(title){const strong=$("strong","",copy);strong.textContent=title+" ";}copy.append(toNode(message));
 if(action?.label){const button=$("button","ui-notice__action",element);button.type="button";button.textContent=action.label;button.onclick=action.onClick;}
 if(dismissible){const button=$("button","ui-banner__close",element);button.type="button";button.textContent="×";button.setAttribute("aria-label","关闭");button.onclick=()=>element.remove();}
 return {element,close:()=>element.remove()};
}
export function modal({title="弹窗",content="",size="md",actions=[],...opts}={}){
 const layer=createLayer("modal",{label:title,...opts});layer.panel.dataset.size=size;
 addHeader(layer,title);const body=$("div","ui-layer__body",layer.panel);body.append(toNode(content));
 addActions(layer,actions,opts.dismissText);const result=new Promise(resolve=>{layer.resolve=resolve;});
 return {...layer,result,element:layer.overlay};
}
export function alertBox({title="提示",content="",type="info",actions=[],...opts}={}){
 const layer=createLayer("alert",{label:title,...opts});addHeader(layer,title);
 const body=$("div","ui-layer__body",layer.panel);body.dataset.type=type;body.append(toNode(content));
 addActions(layer,actions,"知道了");const result=new Promise(resolve=>{layer.resolve=resolve;});
 return {...layer,result,element:layer.overlay};
}
export function confirm(message,{title="请确认",confirmText="确认",cancelText="取消",danger=false,...opts}={}){
 return modal({title,content:message,...opts,actions:[{label:cancelText,variant:"secondary",closeValue:false},{label:confirmText,variant:danger?"danger":"primary",onClick:()=>true}]});
}
export function sidebar({title="侧边栏",content="",side="right",width="min(420px,92vw)",...opts}={}){
 const layer=createLayer("sidebar",{label:title,...opts});layer.panel.dataset.side=side;layer.panel.style.setProperty("--ui-sidebar-width",width);
 addHeader(layer,title);const body=$("div","ui-layer__body",layer.panel);body.append(toNode(content));
 const result=new Promise(resolve=>{layer.resolve=resolve;});return {...layer,result,element:layer.overlay};
}
export function bottomSheet({title="更多操作",content="",...opts}={}){
 const layer=createLayer("bottom-sheet",{label:title,...opts});addHeader(layer,title);
 const body=$("div","ui-layer__body",layer.panel);body.append(toNode(content));
 const result=new Promise(resolve=>{layer.resolve=resolve;});return {...layer,result,element:layer.overlay};
}
export function popover(anchor,content,{placement="bottom",gap=8,closeOnOutside=true}={}){
 if(!anchor?.getBoundingClientRect)throw new TypeError("popover requires an anchor element");
 const panel=$("div","ui-popover");panel.setAttribute("role","dialog");panel.tabIndex=-1;panel.append(toNode(content));panel.dataset.placement=placement;
 const previousExpanded=anchor.getAttribute("aria-expanded");anchor.setAttribute("aria-expanded","true");
 const place=()=>{
  if(!panel.isConnected)return;const a=anchor.getBoundingClientRect(),p=panel.getBoundingClientRect();let top,left;
  const candidates={bottom:[a.bottom+gap,a.left],top:[a.top-p.height-gap,a.left],left:[a.top+(a.height-p.height)/2,a.left-p.width-gap],right:[a.top+(a.height-p.height)/2,a.right+gap]};
  let [y,x]=candidates[placement]||candidates.bottom;
  if(placement==="bottom"&&y+p.height>innerHeight-8&&a.top-p.height-gap>8)[y,x]=candidates.top;
  if(placement==="top"&&y<8&&a.bottom+p.height+gap<innerHeight-8)[y,x]=candidates.bottom;
  top=Math.max(8,Math.min(innerHeight-p.height-8,y));left=Math.max(8,Math.min(innerWidth-p.width-8,x));
  panel.style.top=top+"px";panel.style.left=left+"px";
 };
 place();requestAnimationFrame(place);
 const close=()=>{panel.remove();document.removeEventListener("pointerdown",outside,true);document.removeEventListener("keydown",key,true);window.removeEventListener("resize",place);window.removeEventListener("scroll",place,true);
  if(previousExpanded===null)anchor.removeAttribute("aria-expanded");else anchor.setAttribute("aria-expanded",previousExpanded);};
 const outside=e=>{if(!panel.contains(e.target)&&!anchor.contains(e.target))close();};
 const key=e=>{if(e.key==="Escape"){e.stopPropagation();close();anchor.focus();}};
 if(closeOnOutside)queueMicrotask(()=>document.addEventListener("pointerdown",outside,true));
 document.addEventListener("keydown",key,true);window.addEventListener("resize",place);window.addEventListener("scroll",place,true);
 return {element:panel,close};
}
export const floatingPanel=popover;

/** A non-modal, draggable desktop-style floating window. */
export function floatingWindow({title="浮动窗口",content="",width=420,height="auto",x,y,draggable=true,resizable=true,minimizable=true,maximizable=true,onClose}={}){
 const panel=$("section","ui-window");panel.style.resize=resizable?"both":"none";panel.setAttribute("role","dialog");panel.setAttribute("aria-label",title);panel.tabIndex=-1;
 panel.style.width=typeof width==="number"?width+"px":width;if(height!=="auto")panel.style.height=typeof height==="number"?height+"px":height;
 const rectW=typeof width==="number"?width:420,rectH=typeof height==="number"?height:260;
 panel.style.left=(x??Math.max(12,(innerWidth-rectW)/2))+"px";panel.style.top=(y??Math.max(12,(innerHeight-rectH)/2))+"px";
 const bar=$("header","ui-window__bar",panel);const heading=$("strong","ui-window__title",bar);heading.textContent=title;
 const controls=$("div","ui-window__controls",bar);
 let maximized=false,minimized=false,restore=null;
 const button=(label,action)=>{const b=$("button","ui-window__control",controls);b.type="button";b.textContent=label;b.setAttribute("aria-label",action);b.onclick=action==="关闭窗口"?close:action==="最小化窗口"?()=>{minimized=!minimized;panel.dataset.minimized=String(minimized);}:()=>{if(!maximized){restore={left:panel.style.left,top:panel.style.top,width:panel.style.width,height:panel.style.height};Object.assign(panel.style,{left:"12px",top:"12px",width:"calc(100vw - 24px)",height:"calc(100dvh - 24px)"});}else if(restore)Object.assign(panel.style,restore);maximized=!maximized;panel.dataset.maximized=String(maximized);};return b;};
 if(minimizable)button("—","最小化窗口");if(maximizable)button("□","最大化窗口");if(onClose!==false)button("×","关闭窗口");
 const body=$("div","ui-window__body",panel);body.append(toNode(content));document.body.append(panel);
 let dragging=false,startX=0,startY=0,originX=0,originY=0;
 const down=e=>{if(!draggable||e.button!==0||e.target.closest("button"))return;dragging=true;const r=panel.getBoundingClientRect();startX=e.clientX;startY=e.clientY;originX=r.left;originY=r.top;bar.setPointerCapture?.(e.pointerId);panel.dataset.dragging="true";};
 const move=e=>{if(!dragging||maximized)return;const left=Math.max(0,Math.min(innerWidth-panel.offsetWidth,originX+e.clientX-startX));const top=Math.max(0,Math.min(innerHeight-48,originY+e.clientY-startY));panel.style.left=left+"px";panel.style.top=top+"px";};
 const up=()=>{dragging=false;delete panel.dataset.dragging;};
 bar.addEventListener("pointerdown",down);bar.addEventListener("pointermove",move);bar.addEventListener("pointerup",up);bar.addEventListener("pointercancel",up);
 const close=()=>{panel.remove();bar.removeEventListener("pointerdown",down);bar.removeEventListener("pointermove",move);bar.removeEventListener("pointerup",up);bar.removeEventListener("pointercancel",up);onClose?.();};
 return {element:panel,close,focus:()=>panel.focus(),minimize:()=>{minimized=true;panel.dataset.minimized="true";},maximize:()=>{if(!maximized){restore={left:panel.style.left,top:panel.style.top,width:panel.style.width,height:panel.style.height};Object.assign(panel.style,{left:"12px",top:"12px",width:"calc(100vw - 24px)",height:"calc(100dvh - 24px)"});maximized=true;panel.dataset.maximized="true";}}};
}

export function tooltip(anchor,content,{placement="top",delay=350}={}){
 let tip=null,timer=null;const id="ui-tooltip-"+Math.random().toString(36).slice(2);
 const show=()=>{if(tip)return;tip=$("div","ui-tooltip-bubble");tip.id=id;tip.setAttribute("role","tooltip");tip.textContent=String(content);
  const r=anchor.getBoundingClientRect(),b=tip.getBoundingClientRect(),gap=9;let top=r.top-b.height-gap,left=r.left+(r.width-b.width)/2;
  if(placement==="bottom")top=r.bottom+gap;if(placement==="left"){top=r.top+(r.height-b.height)/2;left=r.left-b.width-gap;}if(placement==="right"){top=r.top+(r.height-b.height)/2;left=r.right+gap;}
  tip.style.top=Math.max(8,Math.min(innerHeight-b.height-8,top))+"px";tip.style.left=Math.max(8,Math.min(innerWidth-b.width-8,left))+"px";anchor.setAttribute("aria-describedby",id);
 };
 const hide=()=>{clearTimeout(timer);tip?.remove();tip=null;anchor.removeAttribute("aria-describedby");};
 const enter=()=>{timer=setTimeout(show,delay);};anchor.addEventListener("pointerenter",enter);anchor.addEventListener("pointerleave",hide);anchor.addEventListener("focus",show);anchor.addEventListener("blur",hide);
 return {show,close:hide,destroy(){hide();anchor.removeEventListener("pointerenter",enter);anchor.removeEventListener("pointerleave",hide);anchor.removeEventListener("focus",show);anchor.removeEventListener("blur",hide);}};
}
const MOTION_PRESETS={
 "fade-in":[{opacity:0},{opacity:1}],
 "fade-up":[{opacity:0,transform:"translateY(18px)"},{opacity:1,transform:"none"}],
 "scale-in":[{opacity:0,transform:"scale(.94)"},{opacity:1,transform:"scale(1)"}],
 "slide-left":[{opacity:0,transform:"translateX(22px)"},{opacity:1,transform:"none"}],
 "slide-right":[{opacity:0,transform:"translateX(-22px)"},{opacity:1,transform:"none"}],
 "slide-up":[{opacity:0,transform:"translateY(24px)"},{opacity:1,transform:"none"}],
 "slide-down":[{opacity:0,transform:"translateY(-24px)"},{opacity:1,transform:"none"}],
 "pulse":[{transform:"scale(1)"},{transform:"scale(1.045)"},{transform:"scale(1)"}],
 "shake":[{transform:"translateX(0)"},{transform:"translateX(-5px)"},{transform:"translateX(5px)"},{transform:"translateX(0)"}],
 "float":[{transform:"translateY(0)"},{transform:"translateY(-7px)"},{transform:"translateY(0)"}],
 "flip-in":[{opacity:0,transform:"perspective(600px) rotateX(-12deg)"},{opacity:1,transform:"perspective(600px) rotateX(0)"}]
};
export const MOTION_NAMES=Object.freeze(Object.keys(MOTION_PRESETS));
export function animate(element,name="fade-in",{duration=280,easing="cubic-bezier(.2,.8,.2,1)",fill="both",iterations=1,direction="normal"}={}){
 if(!element?.animate||!MOTION_PRESETS[name])throw new TypeError("Unknown animation: "+name);
 if(prefersReducedMotion())return {finished:Promise.resolve(),cancel(){}};
 return element.animate(MOTION_PRESETS[name],{duration,easing,fill,iterations,direction});
}
export function revealOnScroll(selector="[data-ui-reveal]",{root=document,threshold=.12,once=true}={}){
 const items=[...root.querySelectorAll(selector)];
 if(!("IntersectionObserver" in window)){items.forEach(node=>node.dataset.revealed="true");return {destroy(){}};}
 const observer=new IntersectionObserver(entries=>entries.forEach(entry=>{
  if(entry.isIntersecting){entry.target.dataset.revealed="true";if(once)observer.unobserve(entry.target);}
  else if(!once)delete entry.target.dataset.revealed;
 }),{threshold});
 items.forEach(node=>observer.observe(node));return {destroy:()=>observer.disconnect()};
}
export function closeAllLayers(){[...layerStack].reverse().forEach(layer=>layer.close(false));}
export const OVERLAY_STYLE_NAMES=STYLE_NAMES;

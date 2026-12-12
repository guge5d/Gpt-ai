const STYLE_NAMES = ["material", "liquid", "flat", "depth"];
export function setStyle(style, target = document.documentElement) {
  if (!STYLE_NAMES.includes(style)) throw new TypeError("Unknown UI style: " + style);
  target.dataset.style = style;
}
export function setTheme(theme, target = document.documentElement) {
  if (!["light", "dark"].includes(theme)) throw new TypeError("Theme must be light or dark");
  target.dataset.theme = theme;
}
export function setRadius(radius, target = document.documentElement) {
  target.style.setProperty("--ui-radius-md", typeof radius === "number" ? radius + "px" : radius);
}
export function setAccent(color, target = document.documentElement) { target.style.setProperty("--ui-primary", color); }
function make(tag, className, parent = document.body) { const node=document.createElement(tag); if(className)node.className=className; parent.append(node); return node; }
export function toast(message,{type="info",duration=3200}={}) {
 let region=document.querySelector(".ui-toast-region"); if(!region)region=make("div","ui-toast-region");
 region.setAttribute("aria-live","polite"); const item=make("div","ui-toast",region); item.dataset.type=type;
 item.setAttribute("role",type==="error"?"alert":"status"); item.textContent=message;
 const timer=window.setTimeout(()=>item.remove(),duration);
 item.addEventListener("click",()=>{window.clearTimeout(timer);item.remove();});
 return {close:()=>{window.clearTimeout(timer);item.remove();}};
}
export function dialog({title="提示",content="",actions=[],closeOnBackdrop=true}={}) {
 const overlay=make("div","ui-overlay"); const panel=make("section","ui-dialog",overlay);
 panel.setAttribute("role","dialog");panel.setAttribute("aria-modal","true");panel.setAttribute("aria-label",title);
 const head=make("header","ui-dialog__head",panel);const heading=make("h2","",head);heading.textContent=title;
 const closeButton=make("button","",head);closeButton.type="button";closeButton.textContent="×";closeButton.setAttribute("aria-label","关闭");
 const body=make("div","ui-dialog__body",panel);if(content instanceof Node)body.append(content);else body.textContent=String(content);
 const foot=make("footer","ui-dialog__foot",panel);let resolvePromise;const result=new Promise(resolve=>{resolvePromise=resolve;});
 const finish=value=>{overlay.remove();resolvePromise(value);};
 closeButton.addEventListener("click",()=>finish(false));
 overlay.addEventListener("click",e=>{if(closeOnBackdrop&&e.target===overlay)finish(false);});
 panel.addEventListener("keydown",e=>{if(e.key==="Escape")finish(false);});
 for(const action of actions){const button=make("button","",foot);button.type="button";button.textContent=action.label;
 if(action.variant==="secondary"){button.style.background="var(--ui-surface-2)";button.style.color="var(--ui-text)";}
 button.addEventListener("click",async()=>{const value=action.onClick?await action.onClick():true;if(value!==false)finish(value);});}
 closeButton.focus();return {element:overlay,result,close:()=>finish(false)};
}
export function drawer({content="",side="right",width="min(420px,90vw)"}={}) {
 const overlay=make("div","ui-overlay");const panel=make("aside","ui-drawer",overlay);
 panel.style.insetBlock = "0"; panel.style.insetInlineStart = side === "left" ? "0" : "auto"; panel.style.insetInlineEnd = side === "left" ? "auto" : "0";panel.style.width=width;
 panel.setAttribute("role","dialog");panel.setAttribute("aria-modal","true");
 if(content instanceof Node)panel.append(content);else panel.textContent=String(content);
 const close=()=>overlay.remove();overlay.addEventListener("click",e=>{if(e.target===overlay)close();});
 panel.addEventListener("keydown",e=>{if(e.key==="Escape")close();});return {element:overlay,close};
}
export function popover(anchor,content) {
 const node=make("div","ui-popover");if(content instanceof Node)node.append(content);else node.textContent=String(content);
 const rect=anchor.getBoundingClientRect();node.style.position="fixed";
 node.style.top=Math.min(rect.bottom+8,innerHeight-node.offsetHeight-12)+"px";
 node.style.left=Math.min(rect.left,innerWidth-node.offsetWidth-12)+"px";
 const close=()=>{node.remove();document.removeEventListener("pointerdown",outside);};
 const outside=e=>{if(!node.contains(e.target)&&!anchor.contains(e.target))close();};
 queueMicrotask(()=>document.addEventListener("pointerdown",outside));return {element:node,close};
}
export function mountThemePicker(container) {
 const select=make("select","",container);select.setAttribute("aria-label","视觉风格");
 for(const style of STYLE_NAMES){const option=document.createElement("option");option.value=style;option.textContent=style;select.append(option);}
 select.value=document.documentElement.dataset.style||"material";select.addEventListener("change",()=>setStyle(select.value));return select;
}
export {STYLE_NAMES};

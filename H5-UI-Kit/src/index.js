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
  const value = typeof radius === "number" ? radius + "px" : radius;
  for (const [name, factor] of Object.entries({xs:.35,sm:.55,md:1,lg:1.35,xl:1.7})) {
    const numeric = typeof radius === "number" ? radius * factor + "px" : value;
    target.style.setProperty("--ui-radius-" + name, numeric);
  }
  target.style.setProperty("--ui-control-radius", value);
}
export function setAccent(color, target = document.documentElement) { target.style.setProperty("--ui-primary", color); }

/* Installs pointer lifecycle states: held -> released. Hover/focus/pressed/disabled/loading are CSS-native. */
export function initInteractions(root = document) {
  if (root.__uiInteractionsReady) return () => {};
  root.__uiInteractionsReady = true;
  const selector = "button,.ui-button,[role='button'],.ui-action";
  let heldElement = null;
  const down = event => {
    const el = event.target.closest?.(selector);
    if (!el || el.disabled || el.getAttribute("aria-disabled") === "true" || el.dataset.loading === "true") return;
    heldElement = el;
    el.dataset.uiState = "held";
  };
  const release = () => {
    const el = heldElement;
    heldElement = null;
    if (!el || el.dataset.uiState !== "held") return;
    el.dataset.uiState = "released";
    window.setTimeout(() => { if (el.dataset.uiState === "released") delete el.dataset.uiState; }, 300);
  };
  const cancel = () => {
    if (heldElement?.dataset.uiState === "held") delete heldElement.dataset.uiState;
    heldElement = null;
  };
  root.addEventListener("pointerdown", down, true);
  root.addEventListener("pointerup", release, true);
  root.addEventListener("pointercancel", cancel, true);
  root.addEventListener("pointerleave", cancel, true);
  return () => {
    root.removeEventListener("pointerdown", down, true);
    root.removeEventListener("pointerup", release, true);
    root.removeEventListener("pointercancel", cancel, true);
    root.removeEventListener("pointerleave", cancel, true);
    delete root.__uiInteractionsReady;
  };
}
export function setButtonLoading(button, loading = true) {
  if (!button) return;
  button.dataset.loading = String(Boolean(loading));
  button.setAttribute("aria-busy", String(Boolean(loading)));
  if ("disabled" in button) button.disabled = Boolean(loading);
}
function make(tag, className, parent = document.body) { const node=document.createElement(tag); if(className)node.className=className; parent.append(node); return node; }
export function toast(message,{type="info",duration=3200}={}) {
 let region=document.querySelector(".ui-toast-region"); if(!region)region=make("div","ui-toast-region");
 region.setAttribute("aria-live","polite"); const item=make("div","ui-toast",region); item.dataset.type=type;
 item.setAttribute("role",type==="error"?"alert":"status"); item.textContent=message;
 const timer=window.setTimeout(()=>item.remove(),duration);
 item.addEventListener("click",()=>{window.clearTimeout(timer);item.remove();});
 return {element:item,close:()=>{window.clearTimeout(timer);item.remove();}};
}
export function dialog({title="提示",content="",actions=[],closeOnBackdrop=true}={}) {
 const overlay=make("div","ui-overlay"); const panel=make("section","ui-dialog",overlay);
 panel.setAttribute("role","dialog");panel.setAttribute("aria-modal","true");panel.setAttribute("aria-label",title);
 const head=make("header","ui-dialog__head",panel);const heading=make("h2","",head);heading.textContent=title;
 const closeButton=make("button","",head);closeButton.type="button";closeButton.textContent="×";closeButton.setAttribute("aria-label","关闭");
 const body=make("div","ui-dialog__body",panel);if(content instanceof Node)body.append(content);else body.textContent=String(content);
 const foot=make("footer","ui-dialog__foot",panel);let resolvePromise;const result=new Promise(resolve=>{resolvePromise=resolve;});
 let closed=false;const finish=value=>{if(closed)return;closed=true;overlay.remove();resolvePromise(value);};
 closeButton.addEventListener("click",()=>finish(false));
 overlay.addEventListener("click",e=>{if(closeOnBackdrop&&e.target===overlay)finish(false);});
 panel.addEventListener("keydown",e=>{if(e.key==="Escape")finish(false);});
 for(const action of actions){const button=make("button","",foot);button.type="button";button.textContent=action.label;
 if(action.variant==="secondary"){button.style.background="var(--ui-surface-2)";button.style.color="var(--ui-text)";}
 button.addEventListener("click",async()=>{button.disabled=true;try{const value=action.onClick?await action.onClick():true;if(value!==false)finish(value);}finally{button.disabled=false;}});}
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
export function bottomSheet({content="",closeOnBackdrop=true}={}) {
 const overlay=make("div","ui-overlay");const panel=make("section","ui-bottom-sheet",overlay);
 panel.setAttribute("role","dialog");panel.setAttribute("aria-modal","true");
 if(content instanceof Node)panel.append(content);else panel.textContent=String(content);
 const close=()=>overlay.remove();
 if(closeOnBackdrop)overlay.addEventListener("click",e=>{if(e.target===overlay)close();});
 panel.addEventListener("keydown",e=>{if(e.key==="Escape")close();});
 return {element:overlay,close};
}
export function popover(anchor,content) {
 const node=make("div","ui-popover");if(content instanceof Node)node.append(content);else node.textContent=String(content);
 node.style.position="fixed";
 const place=()=>{const rect=anchor.getBoundingClientRect(),box=node.getBoundingClientRect(),gap=8;
  const top=rect.bottom+gap+box.height>innerHeight?Math.max(8,rect.top-box.height-gap):rect.bottom+gap;
  const left=Math.max(8,Math.min(rect.left,innerWidth-box.width-8));
  node.style.top=top+"px";node.style.left=left+"px";
 };
 place();requestAnimationFrame(place);
 const close=()=>{node.remove();document.removeEventListener("pointerdown",outside);window.removeEventListener("resize",place);};
 const outside=e=>{if(!node.contains(e.target)&&!anchor.contains(e.target))close();};
 queueMicrotask(()=>document.addEventListener("pointerdown",outside));
 window.addEventListener("resize",place);return {element:node,close};
}
export function mountThemePicker(container) {
 const select=make("select","",container);select.setAttribute("aria-label","视觉风格");
 for(const style of STYLE_NAMES){const option=document.createElement("option");option.value=style;option.textContent=style;select.append(option);}
 select.value=document.documentElement.dataset.style||"material";select.addEventListener("change",()=>setStyle(select.value));return select;
}
if (typeof document !== "undefined") {
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", () => initInteractions());
  else initInteractions();
}
export {STYLE_NAMES};

// Extended overlay, notification and motion APIs.
export { notify, banner, alertBox, modal, confirm, sidebar, tooltip, animate, revealOnScroll, closeAllLayers, OVERLAY_STYLE_NAMES } from "./overlays.js";

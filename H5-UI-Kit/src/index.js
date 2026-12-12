import {notify,modal,sidebar,bottomSheet,popover,tooltip,animate,revealOnScroll,closeAllLayers,banner,alertBox,confirm,floatingPanel,floatingWindow,MOTION_NAMES} from "./overlays.js";
const STYLE_NAMES=["material","liquid","flat","depth"];
export function setStyle(style,target=document.documentElement){if(!STYLE_NAMES.includes(style))throw new TypeError("Unknown UI style: "+style);target.dataset.style=style;}
export function setTheme(theme,target=document.documentElement){if(!["light","dark"].includes(theme))throw new TypeError("Theme must be light or dark");target.dataset.theme=theme;}
export function setRadius(radius,target=document.documentElement){const value=typeof radius==="number"?radius+"px":radius;for(const[name,factor]of Object.entries({xs:.35,sm:.55,md:1,lg:1.35,xl:1.7})){target.style.setProperty("--ui-radius-"+name,typeof radius==="number"?radius*factor+"px":value);}target.style.setProperty("--ui-control-radius",value);}
export function setAccent(color,target=document.documentElement){target.style.setProperty("--ui-primary",color);}
export function initInteractions(root=document){
 if(root.__uiInteractionsReady)return()=>{};root.__uiInteractionsReady=true;const selector="button,.ui-button,[role='button'],.ui-action";let held=null;
 const down=e=>{const el=e.target.closest?.(selector);if(!el||el.disabled||el.getAttribute("aria-disabled")==="true"||el.dataset.loading==="true")return;held=el;el.dataset.uiState="held";};
 const release=()=>{const el=held;held=null;if(!el||el.dataset.uiState!=="held")return;el.dataset.uiState="released";setTimeout(()=>{if(el.dataset.uiState==="released")delete el.dataset.uiState;},300);};
 const cancel=()=>{if(held?.dataset.uiState==="held")delete held.dataset.uiState;held=null;};
 root.addEventListener("pointerdown",down,true);root.addEventListener("pointerup",release,true);root.addEventListener("pointercancel",cancel,true);root.addEventListener("pointerleave",cancel,true);
 return()=>{root.removeEventListener("pointerdown",down,true);root.removeEventListener("pointerup",release,true);root.removeEventListener("pointercancel",cancel,true);root.removeEventListener("pointerleave",cancel,true);delete root.__uiInteractionsReady;};
}
export function setButtonLoading(button,loading=true){if(!button)return;button.dataset.loading=String(Boolean(loading));button.setAttribute("aria-busy",String(Boolean(loading)));if("disabled"in button)button.disabled=Boolean(loading);}
// Backwards-compatible names now use the same shared component implementations.
export const toast=notify;
export const dialog=modal;
export const drawer=sidebar;
export {notify,modal,sidebar,bottomSheet,popover,tooltip,animate,revealOnScroll,closeAllLayers,banner,alertBox,confirm,floatingPanel,floatingWindow,MOTION_NAMES,STYLE_NAMES};
export function mountThemePicker(container){const select=document.createElement("select");select.className="ui-theme-picker";select.setAttribute("aria-label","视觉风格");for(const style of STYLE_NAMES){const option=document.createElement("option");option.value=style;option.textContent=style;select.append(option);}select.value=document.documentElement.dataset.style||"material";select.addEventListener("change",()=>setStyle(select.value));container.append(select);return select;}
if(typeof document!=="undefined"){if(document.readyState==="loading")document.addEventListener("DOMContentLoaded",()=>initInteractions());else initInteractions();}

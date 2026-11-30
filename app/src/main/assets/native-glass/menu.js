// Android-only semantic adapter. Business handlers, editor selection and data stay in WebView.
(()=>{
 const $=id=>document.getElementById(id),button=$('listMore');if(!button)return;
 let bypass=false,queued=false,source=null,active=false,dismissRequested=false,retainSource=false,serial=0,actions=new Map(),acting=false,anchorKey='',fallbackSource=null,fallbackKey='';
 const blocked=new WeakSet();
 const reducedTransparency=matchMedia('(prefers-reduced-transparency:reduce)');
 const useWebMenu=()=>document.documentElement.dataset.glass==='reduced'||reducedTransparency.matches;
 const style=document.createElement('style');style.textContent='.native-glass-source{visibility:hidden!important}.native-glass-source::backdrop{background:transparent!important}#contextDialog.native-glass-source{visibility:visible!important}#contextDialog.native-glass-source .context-actions{visibility:hidden!important}.native-anchored-menu{position:fixed!important;right:auto!important;bottom:auto!important;margin:0!important;overflow:auto!important;width:min(292px,calc(100vw - 24px))!important}';document.head.append(style);
 // Protected historical format layout is never flattened into native menu items.
 const linkDialog=$('noteLinkDialog')||$('linkDialog');
 const managed=[linkDialog?.id,'menuDialog','contextDialog','folderMenu','folderMoveDialog','nativeAttachmentMenu','nativeHighlightPalette','syncChoiceDialog','syncRecordActions'].filter(Boolean);
 window.easybookNativeGlassLiveTransparency=true;
 const clearAnchor=target=>{
  if(!target.classList.contains('native-anchored-menu'))return;
  target.classList.remove('native-anchored-menu');
  for(const property of ['left','top','max-height'])target.style.removeProperty(property);
 };
 const restore=(target=source)=>{
  if(!target)return;
  target.classList.remove('native-glass-source');
  if(!target.open)clearAnchor(target);
  if(target.id==='contextDialog'){target.querySelector('.context-actions').style.minHeight='';window.easybookPositionContext?.()}
 };
 window.easybookNativeContextHeight=height=>{if(source?.id!=='contextDialog'||!source.open||!Number.isFinite(height))return;const actions=source.querySelector('.context-actions'),value=Math.max(0,Math.min(10000,height))+'px';if(actions.style.minHeight!==value){actions.style.minHeight=value;window.easybookPositionContext?.();anchorKey='';schedule()}};
 const options=rect=>{
  const theme=document.documentElement.dataset.theme;
  return {right:Math.max(0,Math.min(document.documentElement.clientWidth,rect.right)),bottom:Math.max(0,rect.bottom),viewportWidth:document.documentElement.clientWidth,dark:theme==='dark'||theme!=='light'&&matchMedia('(prefers-color-scheme:dark)').matches,layout:$('cards').classList.contains('grid')?'grid':'list',sort:localStorage.getItem('easybook-note-sort')||'updated'};
 };
 const dirty=()=>{if(active||$('formatDialog').open)window.NativeStore.call('ui.glass.invalidate').catch(()=>{})};
 const schedule=()=>{if(queued)return;queued=true;requestAnimationFrame(()=>{
  queued=false;window.easybookSyncFormatSurface?.();dirty();
  if(!acting)discover();
  reanchor();
  if(!fallbackSource)return;
  if(!fallbackSource.open||useWebMenu()){
   clearAnchor(fallbackSource);fallbackSource=null;
   return;
  }
  const bounds=anchor(fallbackSource),key=JSON.stringify(bounds);
  if(bounds&&key!==fallbackKey){fallbackKey=key;positionFallback(fallbackSource,bounds)}
 })};
 const trigger=dialog=>['syncChoiceDialog','syncRecordActions'].includes(dialog?.id)?window.easybookSyncMenuAnchor:dialog?.id==='menuDialog'?$('moreButton'):dialog?.id==='nativeAttachmentMenu'?$('attachmentButton'):dialog?.id==='nativeHighlightPalette'?$('quickHighlight'):null;
 function anchor(dialog){
  const context=dialog?.id==='contextDialog',button=context?dialog.querySelector('.context-actions'):trigger(dialog);if(!button)return null;
  const rect=button.getBoundingClientRect(),vp=window.visualViewport,width=vp?.width||document.documentElement.clientWidth,height=vp?.height||innerHeight,x=vp?.offsetLeft||0,y=vp?.offsetTop||0;
  return {anchorLeft:Math.max(0,Math.min(width,rect.left-x)),anchorTop:Math.max(0,Math.min(height,rect.top-y-(context?8:0))),anchorRight:Math.max(0,Math.min(width,rect.right-x)),anchorBottom:Math.max(0,Math.min(height,(context?rect.top-8:rect.bottom)-y)),viewportWidth:width,viewportHeight:height,placement:['nativeAttachmentMenu','nativeHighlightPalette'].includes(dialog.id)?'above':'below'};
 }
 function positionFallback(dialog,bounds){
  if(dialog.id==='contextDialog')return;
  dialog.classList.add('native-anchored-menu');
  const vp=window.visualViewport,left=vp?.offsetLeft||0,top=vp?.offsetTop||0;
  const width=Math.min(dialog.id==='nativeHighlightPalette'?280:292,bounds.viewportWidth-24),natural=dialog.scrollHeight;
  const above=Math.max(0,bounds.anchorTop-20),below=Math.max(0,bounds.viewportHeight-bounds.anchorBottom-20);
  const up=bounds.placement==='above'?(above>=natural||above>=below):below<natural&&above>below;
  const height=Math.max(1,Math.min(natural,up?above:below));
  dialog.style.maxHeight=height+'px';dialog.style.left=left+Math.max(12,Math.min(bounds.viewportWidth-width-12,(dialog.id==='nativeHighlightPalette'?(bounds.anchorLeft+bounds.anchorRight-width)/2:bounds.anchorRight-width)))+'px';
  dialog.style.top=top+Math.max(12,Math.min(bounds.viewportHeight-height-12,up?bounds.anchorTop-height-8:bounds.anchorBottom+8))+'px';
 }
 function reanchor(){
  if(!source?.open||!active)return;
  const bounds=anchor(source);if(!bounds)return;
  const key=JSON.stringify(bounds);if(key===anchorKey)return;anchorKey=key;
  positionFallback(source,bounds);
  const {placement,...geometry}=bounds;
  window.NativeStore.call('ui.glass.anchor',geometry).catch(()=>{});
 }
 window.easybookNativeGlassReanchor=()=>{anchorKey='';schedule()};
 const visible=element=>element.getClientRects().length&&!element.closest('[hidden]');
 const describe=dialog=>{
  const elements=[...dialog.querySelectorAll('button,summary')].filter(visible).filter(b=>!b.matches('[data-close],#moveCancel'));
  if(!elements.length||elements.length>96)return null;
  const generation=++serial%10000;actions=new Map();
  return elements.map((el,index)=>{
   const id=`panel-${generation}-${index}`;actions.set(id,el);
   const action=dialog.id==='nativeAttachmentMenu'&&el.dataset.contentAction;
   const icon=/^(media|files|table|link|task)$/.test(action)?action:'';
   const label=(el.getAttribute('aria-label')||(icon&&el.querySelector('span')?.textContent)||el.textContent||'操作').trim().replace(/\s+/g,' ').slice(0,120);
   return {id,label,...(icon?{icon}:{}),disabled:!!el.disabled,checked:el.getAttribute('aria-pressed')==='true'||el.getAttribute('aria-checked')==='true',danger:el.classList.contains('danger'),color:/^#[0-9a-f]{6}$/i.test(el.dataset.color||'')?el.dataset.color:''};
  });
 };
 function discover(){
  for(const id of managed){const d=$(id);if(d&&!d.open)blocked.delete(d)}
  if(source){
   if((!source.open||useWebMenu())&&!dismissRequested){
    dismissRequested=true;
    retainSource=source.open;
    const closing=source;
    window.NativeStore.call('ui.glass.dismiss').catch(()=>{if(source===closing)window.easybookNativeGlassFallback()});
   }
   return;
  }
  if(active||useWebMenu())return;
  const dialog=managed.map($).filter(d=>d?.open&&d.dataset.state!=='closing'&&!blocked.has(d)).at(-1);if(!dialog)return;
  const items=describe(dialog);if(!items)return;
  source=dialog;dismissRequested=false;retainSource=false;anchorKey='';const bounds=anchor(dialog);if(bounds)positionFallback(dialog,bounds);const rect=(dialog.id==='contextDialog'?$('contextSurface'):dialog).getBoundingClientRect();
  const kind=dialog.id==='contextDialog'?'context':dialog===linkDialog?'link':dialog.id==='moveDialog'||dialog.id==='folderMoveDialog'?'move':dialog.id==='nativeAttachmentMenu'?'attachment':dialog.id==='nativeHighlightPalette'?'palette':'actions';
  const title=(dialog.querySelector('h2')?.textContent||(dialog.id==='contextDialog'?$('contextTitle').textContent:'操作')).slice(0,120);
  // Hide only the duplicated container, retaining its DOM, modal lifetime and handlers.
  dialog.classList.add('native-glass-source');active=true;
  const request=serial;
  const rejected=()=>{if(source===dialog&&serial===request)window.easybookNativeGlassFallback()};
  window.NativeStore.call('ui.glass.menu',{...options(rect),...(bounds?{...bounds,right:bounds.anchorRight,bottom:bounds.anchorBottom}:{}),kind,title,items,value:kind==='link'?$('linkUrl').value:''}).then(r=>{if(!r.accepted)rejected()}).catch(rejected);
 }
 window.easybookNativeGlassFallback=()=>{
  active=false;
  if(source){if(source.open)blocked.add(source);fallbackSource=source.open?source:null;fallbackKey='';restore();if(source===linkDialog&&source.open)$('linkUrl').focus();source=null;actions.clear();schedule();return}
  bypass=true;button.click();bypass=false;
 };
 window.easybookNativeGlassClosed=(command,draft)=>{
  active=false;
  if(command)return;
  const previous=source;source=null;actions.clear();
  if(retainSource&&previous?.open){
   blocked.add(previous);
   restore(previous);clearAnchor(previous);
   if(previous===linkDialog){
    if(typeof draft==='string')$('linkUrl').value=draft;
    $('linkUrl').focus();
   }
   return;
  }
  if(previous?.id==='nativeAttachmentMenu')window.easybookRich?.releaseSelection();
  if(previous?.open){if(previous.id==='moveDialog')$('moveCancel').click();else previous.close()}
  restore(previous);
 };
 const commands={layout:'viewToggle',select:'selectNotes',checklist:'template'};
 window.easybookNativeGlassCommand=(id,value)=>{
  if(source&&!actions.has(id))return;
  active=false;acting=true;
  const previous=source;source=null;
  const element=previous?(previous.open?actions.get(id):null):(commands[id]?$(commands[id]):id==='sort-title'?document.querySelector('[data-note-sort="title"]'):id==='sort-updated'?document.querySelector('[data-note-sort="updated"]'):null);
  const link=previous!==null&&previous===linkDialog;
  actions.clear();
  if(element?.isConnected&&!element.disabled){
   if(link)$('linkUrl').value=value||'';
   element.click();
  }
  if(link&&previous.open)blocked.add(previous);
  else if(previous?.open)previous.close();
  restore(previous);
  if(link&&previous.open)$('linkUrl').focus();
  button.setAttribute('aria-expanded','false');
  acting=false;schedule();
 };
 button.addEventListener('click',event=>{
  if(bypass||useWebMenu()||document.body.classList.contains('editing')||document.body.classList.contains('selecting'))return;
  event.preventDefault();event.stopImmediatePropagation();active=true;
  window.NativeStore.call('ui.glass.menu',options(button.getBoundingClientRect())).then(r=>{if(!r.accepted)window.easybookNativeGlassFallback()}).catch(window.easybookNativeGlassFallback);
 },true);
 new MutationObserver(schedule).observe(document.documentElement,{subtree:true,childList:true,attributes:true,characterData:true});
 new ResizeObserver(schedule).observe($('contextSurface'));
 document.addEventListener('close',event=>{
  if(event.target!==fallbackSource)return;
  blocked.delete(fallbackSource);
  clearAnchor(fallbackSource);fallbackSource=null;
  schedule();
 },true);
 reducedTransparency.addEventListener('change',schedule);
 document.addEventListener('animationend',schedule,true);document.addEventListener('load',schedule,true);document.addEventListener('scroll',schedule,true);window.addEventListener('resize',schedule);window.visualViewport?.addEventListener('resize',schedule);window.visualViewport?.addEventListener('scroll',schedule);
})();


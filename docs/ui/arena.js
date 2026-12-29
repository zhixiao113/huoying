"use strict";
const $ = selector => document.querySelector(selector);
const theme = document.body.className;
const paths = {
  star: 'M12 2l2.3 7.7L22 12l-7.7 2.3L12 22l-2.3-7.7L2 12l7.7-2.3Z M12 11v2',
  user: 'M15.8 7.5a3.8 3.8 0 1 1-7.6 0 3.8 3.8 0 1 1 7.6 0M4 20a8 6 0 0 1 16 0',
  phone: 'M8 4h8v16H8ZM4 7q-2 5 0 10M20 7q2 5 0 10M11 17h2',
  layers: 'M2 8l10-5 10 5-10 5ZM3 12l9 5 9-5M3 16l9 5 9-5',
  arrow: 'M5 12h14m-6-6 6 6-6 6',
  refresh: 'M20 11a8 8 0 0 0-15-3l-2 3m0-5v5h5m-4 2a8 8 0 0 0 15 3l2-3m0 5v-5h-5',
  edit: 'M4 20l4-1L20 7l-3-3L5 16Z M14 7l3 3',
  shield: 'M12 2L4 5v6q0 7 8 11 8-4 8-11V5ZM9 12l2 2 4-5'
};
function icon(key) {
  return '<svg aria-hidden="true" viewBox="0 0 24 24"><path d="'+paths[key]+'"/></svg>';
}
const nameRow = `<label class="row name">${icon('user')}<span>游戏昵称<small>用于自动选边</small></span>
 <input aria-label="游戏昵称" maxlength="24" autocomplete="off" value="木叶小风" placeholder="填写昵称">${icon('edit')}</label>`;
const overlayRow = `<label class="row overlay">${icon('layers')}<span>对战悬浮窗<small>显示敌方倒计时</small></span>
 <input type="checkbox" role="switch" checked aria-label="显示对战悬浮窗"></label>`;
const buzzRow = `<div class="row buzz">${icon('phone')}<span>震动提醒<small>每轮提醒一次</small></span>
 <label>剩余<input type="number" aria-label="震动提醒剩余秒数" min="0" max="15" required inputmode="numeric" value="1">秒时震动</label></div>`;
const statusRow = `<div class="status"><span id="state">等待对战</span><div class="bars"><i></i><i></i><i></i><i></i></div>
 <span class="cd">替身冷却 <strong>15</strong> 秒</span></div>`;
$('main').innerHTML = `
 <header><div>${icon('star')}火影阵营计时</div><button id="update">${icon('refresh')}检查更新</button></header>
 <section class="art"><div class="title"><em>${{ember:'SHINOBI  /  01',ink:'忍　法　帖',volt:'ARENA　//　01'}[theme]}</em>
 <h1>${{ember:'决斗场',ink:'替身计时',volt:'决斗场'}[theme]}</h1><p>自动选边　·　单格触发</p></div>
 <div class="center"><b>15</b><small>SEC</small></div></section>
 ${statusRow}
 <div class="settings">
 <div class="sub"><h2>${{ember:'出战设置',ink:'战前准备',volt:'战术设置'}[theme]}</h2><button id="test">${icon('phone')}测试震动</button></div>
 <fieldset>${theme==='volt' ? nameRow+buzzRow+overlayRow : nameRow+overlayRow+buzzRow}</fieldset>
 <button id="start"><span>开始采集</span>${icon('arrow')}</button>
 <footer>${icon('shield')}画面仅在本机处理<span>v0.2.10</span></footer>
 </div>
 <output role="status"></output>
 <dialog><h2>检查更新</h2><p>当前版本 v0.2.10</p><p>这是离线预览。正式版将访问 GitHub，发现新版本后下载并校验，安装前需你确认。</p><form method="dialog"><button>知道了</button></form></dialog>`;
const seconds = $('.buzz input'), nickname = $('.name input'), overlay = $('.overlay input');
let timer, hide;
function notify(message) {
  $('output').textContent = message;
  clearTimeout(hide);
  hide = setTimeout(() => $('output').textContent = '', 2100);
}
overlay.onchange = () => $('.overlay small').textContent = overlay.checked ? '显示敌方倒计时' : '仅震动，隐藏倒计时';
$('#update').onclick = () => $('dialog').showModal();
$('#test').onclick = () => notify('模拟震动 · 220 毫秒');
seconds.onfocus = () => seconds.select();
seconds.oninput = () => seconds.setCustomValidity(seconds.validity.badInput || !/^\d+$/.test(seconds.value)
    || Number(seconds.value)>15 ? '请输入 0～15 的整数' : '');
function showSeconds(n) {
  $('.cd strong').textContent = n;
  $('.center b').textContent = n;
}
function stop() {
  clearInterval(timer);
  timer = null;
  document.body.classList.remove('active');
  $('fieldset').disabled = false;
  $('#start span').textContent = '开始采集';
  $('#state').textContent = '等待对战';
  showSeconds(15);
}
$('#start').onclick = () => {
  if (timer) return stop();
  if (!nickname.value.trim()) { nickname.focus(); return notify('请先填写游戏昵称'); }
  if (!seconds.reportValidity()) return;
  const trigger = Number(seconds.value);
  $('fieldset').disabled = true;
  document.body.classList.add('active');
  $('#state').textContent = '我左 · 敌右';
  $('#start span').textContent = '停止采集';
  const deadline = Date.now()+15000;
  let reminded = false;
  function tick() {
    const n = Math.max(0,Math.ceil((deadline-Date.now())/1000));
    showSeconds(n);
    if (!reminded && n<=trigger) {
      notify('剩余 '+trigger+' 秒 · 模拟震动一次');
      reminded = true;
    }
    if (n===0) {
      clearInterval(timer);
      $('#state').textContent = '冷却结束';
    }
  }
  timer = setInterval(tick,100);
  tick();
};

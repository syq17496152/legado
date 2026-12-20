/* 绒绒布艺 · 行为脚本
   ①段落语义分类（首段 / 对白段 / 场景分隔段，与 archive 同口径）
   ②只读语义、无网络、无宿主对象。
   ⚠️ 取壳纪律：`readerTemplate.source` 是**正文根**而非页面壳（拿它找 .fw-page 恒 null
      ⇒ 脚本静默空转）；壳一律从 `#reader-template-root` 现取（换壳会整块替换）。 */
(function () {
  var rt = window.readerTemplate;
  if (!rt) return;

  function shell(event) {
    if (event && event.page && event.page.querySelector) {
      var viaEvent = event.page.querySelector('.fw-page');
      if (viaEvent) return viaEvent;
    }
    var root = document.getElementById('reader-template-root');
    if (!root) return null;
    if (root.classList && root.classList.contains('fw-page')) return root;
    return root.querySelector('.fw-page');
  }

  /**
   * 段落语义分类（"分段正文样式"的可见主体）。
   * 阈值与 archive 严格同口径（`/^[*＊※·•—_\-\s]{3,}$/` 判场景分隔；`/^[“「『"]/` 判对白；
   * 本章首个非分隔段判首段）⇒ 换主题后分段观感连续。
   * 时机：beforeLayout（首屏）+ beforePage（换壳后正文重新注入）都要挂 —— 只挂前者
   * 会让续页壳里的段落丢类。幂等：可重复调用。
   */
  function classifyParagraphs() {
    var source = rt.source;
    if (!source || !source.querySelectorAll) return 0;
    var paragraphs = source.querySelectorAll('.reader-paragraph');
    var lead = true;
    for (var i = 0; i < paragraphs.length; i++) {
      var p = paragraphs[i];
      var text = (p.textContent || '').trim();
      var scene = /^[*＊※·•—_\-\s]{3,}$/.test(text);
      p.classList.toggle('fw-scene', scene);
      p.classList.toggle('fw-dialogue', /^[“「『"]/.test(text));
      var isLead = lead && !!text && !scene;
      p.classList.toggle('fw-lead', isLead);
      if (text && !scene) lead = false;
    }
    return paragraphs.length;
  }

  rt.on('beforeLayout', classifyParagraphs);
  rt.on('beforePage', classifyParagraphs);

  // 换壳（C1）会整块替换作者根壳：借 motionChange 再补一次分类（防丢类）。
  rt.on('motionChange', classifyParagraphs);

  rt.on('dispose', function () {
    var root = shell();
    if (!root) return;
    var paragraphs = (rt.source || {}).querySelectorAll
      ? rt.source.querySelectorAll('.reader-paragraph') : [];
    for (var i = 0; i < paragraphs.length; i++) {
      paragraphs[i].classList.remove('fw-scene', 'fw-dialogue', 'fw-lead');
    }
  });

  classifyParagraphs();
})();

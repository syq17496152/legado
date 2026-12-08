// JS 订阅源模板（js-rss-source AD-04 契约）
// 契约：config + articles(url, page, key) + content(article)
//   可选：routes(article) / episodes(article, routeIndex) —— 必须成对实现
// 返回：articles -> [{title, link, pubDate?, description?, image?, type?}]
//       或 {items: [...], nextUrl: "下一页"}
var config = {
  sourceUrl: "https://example.com/rss",
  sourceName: "我的JS订阅源",
  type: 0,
  sortUrl: "默认::https://example.com/list",
  searchUrl: "https://example.com/search?q={{key}}",
  header: "{}"
};

function articles(url, page, key) {
  var body = java.ajax(url);
  // TODO: 按站点结构解析 body（JSON: JSON.parse(body)；HTML: java.html(body) 选择器）
  return [
    { title: "示例条目", link: url }
  ];
}

function content(article) {
  return java.ajax(article.link);
}

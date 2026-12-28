/** 保留原始数字串、重复键和转义字符，避免将订单号等长数字转为 JS number 后回写。 */
export function formatJson(text: string) {
  const content = text.replace(/^\uFEFF/, '')
  try {
    JSON.parse(content)
  } catch {
    throw new Error('当前内容不是完整的 JSON，请查看原始文本')
  }
  const tokens = content.matchAll(/"(?:[^"\\]|\\.)*"|[{}\[\],:]|[^\s{}\[\],:"]+/g)
  let depth = 0
  let formatted = ''
  const indent = () => '\n' + '  '.repeat(Math.min(depth, 32))
  for (const [token] of tokens) {
    if (token === '{' || token === '[') {
      depth++
      formatted += token + indent()
    } else if (token === '}' || token === ']') {
      depth--
      formatted += indent() + token
    } else if (token === ',') formatted += ',' + indent()
    else formatted += token === ':' ? ': ' : token
    if (formatted.length > 4 * 1024 * 1024) throw new Error('格式化预览过大，请查看原始文本')
  }
  return formatted
}

/** 只提供显示副本。混合内容、CDATA 和用户声明的空白原样保留。 */
export function formatXml(text: string) {
  if (/<!DOCTYPE|<!ENTITY/i.test(text)) throw new Error('含 DTD 或实体声明的 XML 仅支持原文查看')
  const doc = new DOMParser().parseFromString(text, 'application/xml')
  if (doc.querySelector('parsererror')) throw new Error('当前内容不是完整的 XML，请查看原始文本')
  function indent(element: Element, depth: number) {
    if (!element.children.length || depth > 32 || element.getAttribute('xml:space') === 'preserve') return
    if ([...element.childNodes].some((n) => n.nodeType !== Node.ELEMENT_NODE)) return
    const prefix = '\n' + '  '.repeat(depth)
    for (const child of [...element.children]) {
      element.insertBefore(doc.createTextNode(prefix + '  '), child)
      indent(child, depth + 1)
    }
    element.append(doc.createTextNode(prefix))
  }
  indent(doc.documentElement, 0)
  return new XMLSerializer().serializeToString(doc)
}

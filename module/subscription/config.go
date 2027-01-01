package main

import (
	"io"
	"path/filepath"
	"strconv"
	"strings"
	"unicode/utf8"

	"go.yaml.in/yaml/v3"
)

const (
	maxConfig   = 2 << 20
	placeholder = "https://example.com/your-subscription-link"
)

// Work on the syntax tree, never expand aliases or serialize the original
// document. The module template uses anchors and merge keys in proxy-groups.
func parse(source string) map[string]*yaml.Node {
	if len(source) > maxConfig || !utf8.ValidString(source) || strings.ContainsAny(source, "\ufeff\u0085\u2028\u2029") {
		return nil
	}
	d := yaml.NewDecoder(strings.NewReader(source))
	var doc, extra yaml.Node
	if d.Decode(&doc) != nil || len(doc.Content) != 1 || d.Decode(&extra) != io.EOF {
		return nil
	}
	root := doc.Content[0]
	if root.Column != 1 || root.Style&yaml.FlowStyle != 0 || !wellFormed(root, 0, make(map[string]*yaml.Node)) {
		return nil
	}
	return fields(root)
}

func wellFormed(n *yaml.Node, depth int, anchors map[string]*yaml.Node) bool {
	if depth > 100 || n.Style&yaml.TaggedStyle != 0 {
		return false
	}
	if n.Kind == yaml.AliasNode {
		// Only references to already completed nodes, never cycles.
		return n.Alias != nil && anchors[n.Value] == n.Alias
	}
	if n.Kind == yaml.MappingNode {
		keys := make(map[string]bool)
		for i := 0; i < len(n.Content); i += 2 {
			k := n.Content[i]
			if k.Kind != yaml.ScalarNode || keys[k.Value] {
				return false
			}
			keys[k.Value] = true
		}
	}
	for _, child := range n.Content {
		if !wellFormed(child, depth+1, anchors) {
			return false
		}
	}
	if n.Anchor != "" {
		if anchors[n.Anchor] != nil {
			return false
		}
		anchors[n.Anchor] = n
	}
	return true
}

// The edited maps must be explicit: no inherited keys, aliases or anchors
// through which the edit could also change another section.
func fields(n *yaml.Node) map[string]*yaml.Node {
	if n == nil || n.Kind != yaml.MappingNode || n.Anchor != "" {
		return nil
	}
	m := make(map[string]*yaml.Node)
	for i := 0; i < len(n.Content); i += 2 {
		k := n.Content[i]
		if k.Kind != yaml.ScalarNode || k.Tag != "!!str" || k.Value == "" {
			return nil
		}
		m[k.Value] = n.Content[i+1]
	}
	return m
}

func scalar(n *yaml.Node) string {
	if n == nil || n.Kind != yaml.ScalarNode || n.Tag != "!!str" {
		return ""
	}
	return n.Value
}

func addProvider(source string, r request, cache string) (string, int) {
	root := parse(source)
	if root == nil {
		return "", unsupported
	}
	endpoint := root["external-controller"]
	port := strconv.Itoa(r.port)
	if addr := scalar(endpoint); addr != "127.0.0.1:"+port && addr != "localhost:"+port {
		return "", wrongEndpoint
	}
	section := root["proxy-providers"]
	providers := fields(section)
	if section != nil && providers == nil {
		return "", unsupported
	}
	replace := strings.Contains(source, placeholder)
	for name, provider := range providers {
		p := fields(provider)
		if p == nil || name == "default" || (p["path"] != nil && scalar(p["path"]) == "") {
			return "", unsupported
		}
		switch scalar(p["type"]) {
		case "http":
			if scalar(p["url"]) == "" {
				return "", unsupported
			}
		case "file":
			if scalar(p["path"]) == "" {
				return "", unsupported
			}
		case "inline":
			if p["payload"] == nil || p["payload"].Kind != yaml.SequenceNode {
				return "", unsupported
			}
		default:
			return "", unsupported
		}
		if replace {
			if len(providers) != 1 || name != "订阅" || scalar(p["url"]) != placeholder ||
				len(p) != 6 || scalar(p["client-fingerprint"]) != "chrome" {
				return "", unsupported
			}
		} else if name == r.name || scalar(p["url"]) == r.url {
			return "", duplicate
		}
		if filepath.Clean(scalar(p["path"])) == filepath.Clean(cache) {
			return "", unsupported
		}
	}

	nl := "\n"
	if strings.Contains(source, "\r\n") {
		nl = "\r\n"
	}
	if strings.Contains(strings.ReplaceAll(source, nl, ""), "\r") {
		return "", unsupported
	}
	indent := 2
	start, end, prefix := 0, 0, ""
	switch {
	case replace:
		if len(providers) == 0 {
			return "", unsupported
		}
		start = lineStart(source, section.Content[0].Line)
		old := providerBlock("订阅", placeholder, "./proxy_providers/jichang.yaml", indent, nl)
		if !strings.HasPrefix(source[start:], old) {
			return "", unsupported
		}
		end = start + len(old)
	case section == nil:
		// Insert before a known top-level line, not after a possible YAML '...'.
		start = lineStart(source, endpoint.Line)
		end, prefix = start, "proxy-providers:"+nl
	case len(providers) == 0:
		// Only the exact inline empty mapping can be safely opened up.
		start = lineStart(source, section.Line)
		line, _, _ := strings.Cut(source[start:], nl)
		if strings.TrimSpace(line) != "proxy-providers: {}" {
			return "", unsupported
		}
		end, prefix = start+len(line), "proxy-providers:"+nl
	default:
		if section.Style&yaml.FlowStyle != 0 {
			return "", unsupported
		}
		first := section.Content[0]
		indent = first.Column - 1
		start = lineStart(source, first.Line)
		if indent < 1 || indent > 64 || !strings.HasPrefix(source[start:], strings.Repeat(" ", indent)) {
			return "", unsupported
		}
		end = start
	}
	block := providerBlock(strconv.Quote(r.name), r.url, cache, indent, nl)
	result := source[:start] + prefix + block + source[end:]
	want := len(providers) + 1
	if replace {
		want--
	}
	// Fail closed if line-based insertion didn't create exactly that provider.
	check := parse(result)
	added := fields(check["proxy-providers"])
	entry := fields(added[r.name])
	if len(added) != want || scalar(check["external-controller"]) != scalar(endpoint) ||
		scalar(entry["url"]) != r.url || scalar(entry["path"]) != cache || strings.Contains(result, placeholder) {
		return "", unsupported
	}
	return result, confirmed
}

func lineStart(source string, line int) int {
	offset := 0
	for i := 1; i < line; i++ {
		offset += strings.IndexByte(source[offset:], '\n') + 1
	}
	return offset
}

// Keep the module's health-check defaults. Only the exact original (unquoted
// key) block is eligible for replacement; all new keys are quoted scalars.
func providerBlock(key, address, cache string, indent int, nl string) string {
	body := key + ":\n  type: http\n  url: " + strconv.Quote(address) + `
  interval: 3600
  health-check:
    enable: true
    url: https://www.gstatic.com/generate_204
    timeout: 1500
    interval: 600
    lazy: true
  path: ` + cache + `
  client-fingerprint: chrome`
	pad := strings.Repeat(" ", indent)
	return pad + strings.ReplaceAll(body, "\n", nl+pad) + nl
}

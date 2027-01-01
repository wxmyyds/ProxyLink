package main

import (
	"os"
	"strconv"
	"strings"
	"testing"
)

const (
	testInput = `{"name":"Alpha","url":"https://example.invalid/a?q=1&b=%2B+%23","port":9090}`
	endpoint  = "external-controller: 127.0.0.1:9090\n"
	testCache = "./proxy_providers/proxylink-SYNTHETIC.yaml"
)

func TestStrictRequest(t *testing.T) {
	padded := testInput + strings.Repeat(" ", maxRequest-len(testInput))
	if r, ok := readRequest(strings.NewReader(padded)); !ok || r.name != "Alpha" || r.port != 9090 {
		t.Fatal("valid request at the size limit rejected")
	}
	for i, input := range []string{
		"", "null", "[]", "{}", testInput + "{}", testInput + "!", padded + " ",
		strings.Replace(testInput, "Alpha", "\xff", 1), strings.Replace(testInput, "Alpha", `\uD800`, 1),
		strings.Replace(testInput, "name", "Name", 1), strings.Replace(testInput, "9090", `"9090"`, 1),
		strings.Replace(testInput, "9090", "0", 1), strings.Replace(testInput, "9090", "65536", 1),
		strings.Replace(testInput, "{", `{"name":"X",`, 1), strings.Replace(testInput, "{", `{"path":"X",`, 1),
	} {
		if _, ok := readRequest(strings.NewReader(input)); ok {
			t.Errorf("invalid request %d accepted", i)
		}
	}
	for i, name := range []string{"", " ", " x", ".", "..", "default", "DEFAULT", "a\n", "\u0000", "a\u202e",
		"a\u2069", "a\u200b", "http://host", "foo?token", strings.Repeat("甲", 81)} {
		if validName(name) {
			t.Errorf("invalid name %d accepted", i)
		}
	}
	long := "https://example.invalid/"
	long += strings.Repeat("x", 4096-len(long))
	if !validName(strings.Repeat("甲", 80)) || !validURL(long) || !validURL("http://[::1]:8080/test") {
		t.Fatal("valid name or URL rejected")
	}
	for i, address := range []string{
		"", long + "x", placeholder, "file:///x", "https:opaque", "http://", "http://:80", "https://user:pass@host/",
		"https://@host/", "https://host/#fragment", "https://host:65536", "http://host:0", "http://[bad]/", "https://host/a b",
		"https://host/\n", "https://host/\u202e", "https://host/\\x", "https://host/?x=%zz",
	} {
		if validURL(address) {
			t.Errorf("invalid URL %d accepted", i)
		}
	}
}

func TestSurgicalInsert(t *testing.T) {
	r := request{`*key: "name" # /..\x`, "https://example.invalid/x?a=1&b=%22%23+", 9090}
	original := `# keep comments
external-controller: 'localhost:9090'
anchor: &group {type: select}
proxy-providers: # original
    # keep provider
    existing: {type: file, path: ./existing.yaml}
proxy-groups:
  - <<: *group
    name: Test
...
`
	for _, nl := range []string{"\n", "\r\n"} {
		source := strings.ReplaceAll(original, "\n", nl)
		out, code := addProvider(source, r, testCache)
		block := providerBlock(strconv.Quote(r.name), r.url, testCache, 4, nl)
		if code != confirmed || strings.Replace(out, block, "", 1) != source {
			t.Fatal("existing YAML was changed")
		}
		entry := fields(fields(parse(out)["proxy-providers"])[r.name])
		if scalar(entry["type"]) != "http" || scalar(entry["url"]) != r.url || entry["interval"].Value != "3600" {
			t.Fatal("quoted provider did not round trip")
		}
	}
	for _, source := range []string{endpoint, endpoint + "proxy-providers: {}\n", "---\n" + endpoint + "...\n"} {
		if _, code := addProvider(source, r, testCache); code != confirmed {
			t.Errorf("empty provider section rejected: %d", code)
		}
	}
}

func TestRefuseUnsafeYAML(t *testing.T) {
	r := request{"new", "https://example.invalid/new", 9090}
	template, err := os.ReadFile("../../module/config.yaml")
	if err != nil {
		t.Fatal(err)
	}
	for i, source := range []string{
		"", "[1, 2]", strings.Repeat(" ", maxConfig+1), "\xff", endpoint + "bad: [x", endpoint + endpoint,
		endpoint + "---\n" + endpoint, endpoint + "key: !custom x", endpoint + "<<: {a: x}",
		endpoint + "a: &a [*a]", endpoint + "proxy-providers: []", endpoint + "proxy-providers: {x: {type: file, path: f}}",
		endpoint + "proxy-providers:\n  a: {type: http}", endpoint + "proxy-providers:\n  a: {type: unknown}",
		endpoint + "proxy-providers:\n  a: {type: file, path: f}\n  a: {type: file, path: g}",
		endpoint + "proxy-providers:\n  a: {type: file, path: f, path: x}",
		endpoint + "p: &a {type: file, path: f}\nproxy-providers:\n  a: *a",
		endpoint + "proxy-providers:\n  a: {type: file, path: " + testCache + "}",
		endpoint + "# " + placeholder, strings.Replace(string(template), "jichang.yaml", "custom.yaml", 1),
		strings.Replace(string(template), "client-fingerprint: chrome", "client-fingerprint: chrome\n    proxy: DIRECT", 1),
	} {
		if out, code := addProvider(source, r, testCache); code != unsupported || out != "" {
			t.Errorf("unsafe configuration %d: status %d", i, code)
		}
	}
	for _, addr := range []string{"localhost:9091", "[::1]:9090", "0.0.0.0:9090", "127.0.0.2:9090", "host:9090", ":9090"} {
		if _, code := addProvider("external-controller: '"+addr+"'\n", r, testCache); code != wrongEndpoint {
			t.Errorf("unexpected endpoint status %d", code)
		}
	}
}

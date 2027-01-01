// subscription-controller accepts one request on stdin. Only a confirmed
// commit emits a fixed receipt; no configuration or parser errors are printed.
package main

import (
	"bytes"
	"encoding/json"
	"io"
	"net/netip"
	"net/url"
	"os"
	"strconv"
	"strings"
	"unicode"
	"unicode/utf8"
)

const (
	confirmed     = 0
	duplicate     = 20
	unsupported   = 21
	busy          = 22
	unavailable   = 23
	invalid       = 24
	wrongEndpoint = 25

	maxRequest = 16384
	receipt    = "proxylink:added\n"
)

type request struct {
	name string
	url  string
	port int
}

func main() {
	status := unavailable
	defer func() {
		if recover() != nil {
			status = unavailable
		}
		os.Exit(status)
	}()
	if len(os.Args) != 1 {
		status = invalid
		return
	}
	if os.Geteuid() != 0 {
		return
	}
	self, err := os.Stat("/proc/self/exe")
	if err == nil {
		status = run(os.Stdin, os.Stdout, "/data/adb", self)
	}
}

func run(input io.Reader, output io.Writer, adb string, self os.FileInfo) int {
	r, ok := readRequest(input)
	if !ok {
		return invalid
	}
	if status := update(adb, self, r); status != confirmed {
		return status
	}
	if n, err := io.WriteString(output, receipt); err != nil || n != len(receipt) {
		return unavailable
	}
	return confirmed
}

func readRequest(input io.Reader) (request, bool) {
	var r request
	b, err := io.ReadAll(io.LimitReader(input, maxRequest+1))
	if err != nil || len(b) > maxRequest || !utf8.Valid(b) {
		return r, false
	}
	// Struct decoding would silently accept duplicate and case-folded keys.
	d := json.NewDecoder(bytes.NewReader(b))
	if t, err := d.Token(); err != nil || t != json.Delim('{') {
		return r, false
	}
	fields := map[string]any{"name": &r.name, "url": &r.url, "port": &r.port}
	for d.More() {
		t, err := d.Token()
		key, ok := t.(string)
		if err != nil || !ok || fields[key] == nil || d.Decode(fields[key]) != nil {
			return r, false
		}
		delete(fields, key)
	}
	if t, err := d.Token(); err != nil || t != json.Delim('}') || len(fields) != 0 {
		return r, false
	}
	_, err = d.Token()
	return r, err == io.EOF && r.port > 0 && r.port <= 65535 && validName(r.name) && validURL(r.url)
}

func unsafeRune(c rune) bool {
	return c == utf8.RuneError || unicode.IsControl(c) || unicode.Is(unicode.Cf, c) ||
		c == '\u2028' || c == '\u2029'
}

func validName(s string) bool {
	return s != "" && strings.TrimSpace(s) == s && s != "." && s != ".." && !strings.EqualFold(s, "default") &&
		utf8.RuneCountInString(s) <= 80 && strings.IndexFunc(s, unsafeRune) < 0 &&
		!strings.Contains(s, "://") && !strings.Contains(s, "?")
}

func validURL(s string) bool {
	if len(s) > 4096 || strings.Contains(s, placeholder) || strings.ContainsAny(s, `\<>"#`) ||
		strings.IndexFunc(s, unsafeRune) >= 0 || strings.IndexFunc(s, unicode.IsSpace) >= 0 {
		return false
	}
	u, err := url.Parse(s)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.User != nil ||
		u.Hostname() == "" || strings.HasSuffix(u.Host, ":") {
		return false
	}
	if strings.ContainsAny(u.Host, "[]") || strings.Contains(u.Hostname(), ":") {
		ip, err := netip.ParseAddr(u.Hostname())
		if err != nil || !ip.Is6() || !strings.HasPrefix(u.Host, "[") {
			return false
		}
	}
	if p := u.Port(); p != "" {
		if n, err := strconv.ParseUint(p, 10, 16); err != nil || n == 0 {
			return false
		}
	}
	_, err = url.QueryUnescape(u.RawQuery)
	return err == nil
}

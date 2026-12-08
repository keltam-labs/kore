package kore

import (
	"fmt"
	"regexp"
	"strings"
)

func supportsDeepLinks(version string) bool {
	return supportsKoreMinor(version, "7", true)
}

type deepLinksConfig struct {
	Scheme  string   `json:"scheme,omitempty"`
	Domains []string `json:"domains,omitempty"`
}

var linkScheme = regexp.MustCompile(`^[a-z][a-z0-9+.-]*$`)
var linkDomain = regexp.MustCompile(`^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$`)

func (c deepLinksConfig) validate() error {
	if c.Scheme != "" && (!linkScheme.MatchString(c.Scheme) || c.Scheme == "http" || c.Scheme == "https") {
		return fmt.Errorf("deepLinks.scheme debe ser un esquema propio en minúsculas: %q", c.Scheme)
	}
	seen := make(map[string]bool, len(c.Domains))
	for _, domain := range c.Domains {
		if len(domain) > 253 || !linkDomain.MatchString(domain) {
			return fmt.Errorf("deepLinks.domains requiere nombres de dominio en minúsculas: %q", domain)
		}
		if seen[domain] {
			return fmt.Errorf("dominio repetido en deepLinks.domains: %q", domain)
		}
		seen[domain] = true
	}
	return nil
}

func (c *config) setDeepLinkDefaults() {
	if c.DeepLinks == nil {
		c.DeepLinks = &deepLinksConfig{}
	}
	if c.DeepLinks.Scheme == "" {
		c.DeepLinks.Scheme = strings.ReplaceAll(c.BasePackage, "_", "-")
	}
}

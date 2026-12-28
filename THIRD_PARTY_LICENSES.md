# Third-party licenses

The following license applies to vendored files under `.agents/skills/` and their `.claude/skills/` symlink aliases. It does not apply to the entire UniversalMemory project.

Upstream source: https://github.com/mattpocock/skills

## MIT License

Copyright (c) 2026 Matt Pocock

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## SQLCipher Community Edition (Android)

UniversalMemory uses the Community Edition artifact
`net.zetetic:sqlcipher-android:4.22.0@aar` for the Android encrypted database
foundation. The artifact is distributed under Zetetic's Community Edition
BSD-style license. The applicable license text and attribution requirements are
published by Zetetic at:

https://www.zetetic.net/sqlcipher/license/

The 4.22.0 Community Android package uses LibTomCrypt 1.18.2 as its default
cryptographic provider. The applicable LibTomCrypt notice is available at:

https://github.com/libtom/libtomcrypt/blob/develop/LICENSE

The Community Edition AAR, rather than a Commercial or Enterprise package, is
the dependency resolved by this project. SQLite and SQLite Android Bindings are
public-domain components used by the package; their notices are available from
the SQLCipher notice page above. This section records only components confirmed
for the resolved Android Community artifact, not the vendor's unrelated platform
or commercial-package notices.

**Pre-release legal/notice verification required:** Before Play Store or public
distribution, confirm whether full BSD-style license texts and copyright notices
for SQLCipher Community Edition 4.22.0 and LibTomCrypt 1.18.2 (along with any
applicable transitive native/runtime library notices) must be embedded inside
the application and/or tracked notice file rather than linked by URL alone.

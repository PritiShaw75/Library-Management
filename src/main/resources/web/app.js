"use strict";

(function () {
  const state = {
    user: null,
    csrfToken: null,
    activeTab: "catalog",
    books: [],
    categories: [],
    students: [],
    loans: [],
    summary: null,
    availabilityFilter: "ALL",
    categoryFilter: "",
    searchQuery: "",
    sortBy: "TITLE_ASC",
    loanFilter: "active",
    loanSearch: "",
    studentSearch: "",
    regAuthMode: "code",
    issueQueue: []
  };

  // Safe DOM factory (zero innerHTML with untrusted text -> immune to XSS)
  function el(tag, attrs, ...children) {
    const node = document.createElement(tag);
    if (attrs) {
      for (const [k, v] of Object.entries(attrs)) {
        if (v === null || v === undefined) continue;
        if (k === "className") {
          node.className = v;
        } else if (k.startsWith("on") && typeof v === "function") {
          node.addEventListener(k.slice(2).toLowerCase(), v);
        } else if (k === "disabled" || k === "checked" || k === "selected" || k === "required") {
          node[k] = Boolean(v);
        } else {
          node.setAttribute(k, String(v));
        }
      }
    }
    for (const child of children) {
      if (child === null || child === undefined) continue;
      if (typeof child === "string" || typeof child === "number") {
        node.appendChild(document.createTextNode(String(child)));
      } else {
        node.appendChild(child);
      }
    }
    return node;
  }

  function svgEl(tag, attrs, text) {
    const node = document.createElementNS("http://www.w3.org/2000/svg", tag);
    if (attrs) {
      for (const [k, v] of Object.entries(attrs)) {
        node.setAttribute(k, String(v));
      }
    }
    if (text !== undefined) {
      node.textContent = String(text);
    }
    return node;
  }

  function clearNode(node) {
    while (node.firstChild) {
      node.removeChild(node.firstChild);
    }
  }

  function showToast(message, type) {
    const container = document.getElementById("toast-container");
    const toast = el("div", {
      className: "toast " + (type === "error" ? "toast-error" : "toast-success")
    }, message);
    container.appendChild(toast);
    setTimeout(() => {
      if (toast.parentNode) toast.parentNode.removeChild(toast);
    }, 4000);
  }

  async function apiFetch(url, options) {
    const opts = Object.assign({ credentials: "same-origin", headers: {} }, options || {});
    if (opts.body && typeof opts.body === "object" && !(opts.body instanceof FormData)) {
      opts.headers["Content-Type"] = "application/json";
      opts.body = JSON.stringify(opts.body);
    }
    if (opts.method && opts.method.toUpperCase() !== "GET" && state.csrfToken) {
      opts.headers["X-CSRF-Token"] = state.csrfToken;
    }
    const resp = await fetch(url, opts);
    const contentType = resp.headers.get("Content-Type") || "";
    if (contentType.includes("text/csv")) {
      if (!resp.ok) throw new Error("Export failed.");
      return await resp.text();
    }
    const data = await resp.json();
    if (resp.status === 401 && state.user) {
      state.user = null;
      state.csrfToken = null;
      showAuthScreen(false, data.message || "Session expired. Please sign in again.");
      throw new Error(data.message || "Session expired.");
    }
    if (!resp.ok || data.ok === false) {
      throw new Error(data.message || "Request failed.");
    }
    return data;
  }

  // Deterministic procedural SVG book jacket per ISBN/category
  const COVER_PALETTES = [
    ["#1B365D", "#F59E0B"],
    ["#14532D", "#FBBF24"],
    ["#4C1D95", "#FCD34D"],
    ["#7C2D12", "#FDBA74"],
    ["#1E293B", "#38BDF8"],
    ["#3B0764", "#F472B6"]
  ];

  function createBookCoverSvg(book) {
    let hash = 0;
    const seed = (book.isbn || book.id || "");
    for (let i = 0; i < seed.length; i++) {
      hash = (hash * 31 + seed.charCodeAt(i)) >>> 0;
    }
    const [bg, accent] = COVER_PALETTES[hash % COVER_PALETTES.length];
    const svg = svgEl("svg", {
      viewBox: "0 0 140 190",
      class: "book-cover-svg",
      "aria-hidden": "true"
    });
    svg.appendChild(svgEl("rect", { x: 0, y: 0, width: 140, height: 190, rx: 6, fill: bg }));
    svg.appendChild(svgEl("rect", { x: 0, y: 0, width: 12, height: 190, rx: 3, fill: "rgba(0,0,0,0.28)" }));
    svg.appendChild(svgEl("rect", { x: 18, y: 18, width: 108, height: 4, rx: 2, fill: accent }));
    svg.appendChild(svgEl("text", {
      x: 20, y: 38, fill: accent, "font-size": "8", "font-weight": "700", "font-family": "sans-serif"
    }, (book.category || "BOOK").slice(0, 20).toUpperCase()));

    const words = (book.title || "").split(/\s+/);
    const lines = [];
    let current = "";
    for (const w of words) {
      if ((current + " " + w).trim().length > 15 && current) {
        lines.push(current);
        current = w;
      } else {
        current = (current + " " + w).trim();
      }
      if (lines.length === 3) break;
    }
    if (current && lines.length < 4) lines.push(current);

    lines.forEach((line, idx) => {
      svg.appendChild(svgEl("text", {
        x: 20, y: 66 + idx * 18, fill: "#FFFFFF", "font-size": "12.5", "font-weight": "700", "font-family": "Georgia, serif"
      }, line.slice(0, 17)));
    });

    svg.appendChild(svgEl("text", {
      x: 20, y: 152, fill: "#E2E8F0", "font-size": "9.5", "font-family": "sans-serif"
    }, (book.author || "").slice(0, 22)));
    svg.appendChild(svgEl("text", {
      x: 20, y: 172, fill: "rgba(255,255,255,0.65)", "font-size": "8", "font-family": "monospace"
    }, book.id + " | " + book.publicationYear));
    return svg;
  }

  // Initialization & Auth Flows
  async function init() {
    bindEvents();
    try {
      const health = await apiFetch("/api/health");
      if (health.needsSetup) {
        showAuthScreen(true);
        return;
      }
      try {
        const me = await apiFetch("/api/auth/me");
        onAuthenticated(me);
      } catch (_) {
        showAuthScreen(false);
      }
    } catch (err) {
      showAuthScreen(false, err.message);
    }
  }

  function showAuthMode(mode, errorMsg, infoMsg) {
    document.getElementById("app-view").classList.add("hidden");
    document.getElementById("auth-view").classList.remove("hidden");
    document.getElementById("bootstrap-form").classList.toggle("hidden", mode !== "bootstrap");
    document.getElementById("login-form").classList.toggle("hidden", mode !== "login");
    document.getElementById("forgot-form").classList.toggle("hidden", mode !== "forgot");
    document.getElementById("create-id-form").classList.toggle("hidden", mode !== "create");

    const errBox = document.getElementById("auth-error");
    if (errorMsg) {
      errBox.textContent = errorMsg;
      errBox.classList.remove("hidden");
    } else {
      errBox.classList.add("hidden");
    }

    const infoBox = document.getElementById("auth-info");
    if (infoMsg) {
      infoBox.textContent = infoMsg;
      infoBox.classList.remove("hidden");
    } else {
      infoBox.classList.add("hidden");
    }
  }

  function showAuthScreen(needsSetup, errorMsg, infoMsg) {
    showAuthMode(needsSetup ? "bootstrap" : "login", errorMsg, infoMsg);
  }

  function onAuthenticated(authPayload) {
    state.user = authPayload.user;
    state.csrfToken = authPayload.csrfToken;
    document.getElementById("auth-view").classList.add("hidden");
    document.getElementById("app-view").classList.remove("hidden");
    document.getElementById("header-user-greeting").textContent = "Hello, " + state.user.fullName;
    document.getElementById("header-user-role").textContent = state.user.roleDisplayName;

    const canCatalog = state.user.permissions.manageCatalogAndStudents;
    document.getElementById("hero-add-book-btn").classList.toggle("hidden", !canCatalog);
    document.getElementById("toolbar-add-book-btn").classList.toggle("hidden", !canCatalog);
    document.getElementById("open-add-student-btn").classList.toggle("hidden", !canCatalog);
    document.getElementById("staff-panel").classList.toggle("hidden", !state.user.permissions.manageStaff);
    document.getElementById("verify-hmac-btn").classList.toggle("hidden", !state.user.permissions.manageStaff);
    document.getElementById("seed-demo-btn").classList.toggle("hidden", !state.user.permissions.manageStaff);
    document.getElementById("audit-panel").classList.toggle("hidden", !state.user.permissions.viewAuditAndExport);
    document.getElementById("export-catalog-btn").classList.toggle("hidden", !state.user.permissions.viewAuditAndExport);
    document.getElementById("export-loans-btn").classList.toggle("hidden", !state.user.permissions.viewAuditAndExport);

    switchTab("catalog");
    refreshAllData();
  }

  async function refreshAllData() {
    await Promise.all([loadSummary(), loadBooks(), loadStudents(), loadLoans()]);
    if (state.activeTab === "admin") {
      await loadAdminPanels();
    }
  }

  async function loadSummary() {
    const data = await apiFetch("/api/summary");
    state.summary = data.summary;
    const s = data.summary;
    document.getElementById("header-active-loans").textContent = String(s.activeLoans);
    document.getElementById("subnav-metrics").textContent =
      s.totalTitles + " Titles | " + s.availableCopies + "/" + s.totalCopies +
      " Copies Available | " + s.activeStudents + " Active Students | " +
      s.overdueLoans + " Overdue";
    renderKpis();
  }

  async function loadBooks() {
    const params = new URLSearchParams();
    if (state.searchQuery) params.set("q", state.searchQuery);
    if (state.categoryFilter) params.set("category", state.categoryFilter);
    params.set("availability", state.availabilityFilter);
    const data = await apiFetch("/api/books?" + params.toString());
    state.books = data.books;
    state.categories = data.categories || [];
    renderCategoryControls();
    renderBooksGrid();
    populateCirculationDropdowns();
  }

  async function loadStudents() {
    const params = new URLSearchParams();
    if (state.studentSearch) params.set("q", state.studentSearch);
    const data = await apiFetch("/api/students?" + params.toString());
    state.students = data.students;
    renderStudentsTable();
    populateCirculationDropdowns();
  }

  async function loadLoans() {
    const data = await apiFetch("/api/loans?filter=" + encodeURIComponent(state.loanFilter));
    state.loans = data.loans;
    renderLoansTable();
  }

  async function loadAdminPanels() {
    if (state.user && state.user.permissions.manageStaff) {
      const staffRes = await apiFetch("/api/staff");
      renderStaffTable(staffRes.staff);
    }
    if (state.user && state.user.permissions.viewAuditAndExport) {
      const auditRes = await apiFetch("/api/audit?limit=40");
      renderAuditTable(auditRes.events);
    }
  }

  function renderCategoryControls() {
    const select = document.getElementById("header-category-select");
    const prev = state.categoryFilter;
    clearNode(select);
    select.appendChild(el("option", { value: "" }, "All Categories"));
    for (const cat of state.categories) {
      select.appendChild(el("option", { value: cat, selected: cat === prev }, cat));
    }
    select.value = prev;

    const facetList = document.getElementById("facet-category-list");
    clearNode(facetList);
    facetList.appendChild(el("button", {
      type: "button",
      className: "cat-chip-btn" + (state.categoryFilter === "" ? " active" : ""),
      onClick: () => { state.categoryFilter = ""; loadBooks(); }
    }, el("span", null, "All Categories")));

    for (const cat of state.categories) {
      facetList.appendChild(el("button", {
        type: "button",
        className: "cat-chip-btn" + (state.categoryFilter === cat ? " active" : ""),
        onClick: () => { state.categoryFilter = cat; loadBooks(); }
      }, el("span", null, cat)));
    }
  }

  function renderBooksGrid() {
    const grid = document.getElementById("books-grid");
    clearNode(grid);
    const sorted = state.books.slice().sort((a, b) => {
      switch (state.sortBy) {
        case "AVAIL_DESC": return b.availableCopies - a.availableCopies || a.title.localeCompare(b.title);
        case "YEAR_DESC": return b.publicationYear - a.publicationYear || a.title.localeCompare(b.title);
        case "ID_ASC": return a.id.localeCompare(b.id);
        default: return a.title.localeCompare(b.title);
      }
    });

    const summaryEl = document.getElementById("results-summary-text");
    summaryEl.textContent = "Showing " + sorted.length + " book" + (sorted.length === 1 ? "" : "s")
      + (state.availabilityFilter === "AVAILABLE_ONLY" ? " (Available Now)" : "");

    if (sorted.length === 0) {
      grid.appendChild(el("div", { className: "panel-card" },
        el("h3", null, "No matching books found"),
        el("p", { className: "muted-text" }, "Try clearing filters or add a new book to the catalog.")));
      return;
    }

    for (const book of sorted) {
      const card = el("article", { className: "book-card" },
        el("div", { className: "book-cover-wrap", onClick: () => openBookDetailModal(book) },
          createBookCoverSvg(book)),
        el("span", { className: "book-category-tag" }, book.category),
        el("button", {
          type: "button",
          className: "book-title-btn",
          onClick: () => openBookDetailModal(book)
        }, book.title),
        el("div", { className: "book-author" }, "by " + book.author),
        el("div", { className: "book-meta-row" }, book.id + " | ISBN " + book.isbn + " (" + book.publicationYear + ")"),
        el("div", {
          className: "stock-status " + (book.borrowable ? "stock-in" : "stock-out")
        }, book.borrowable
          ? "In Stock — " + book.availableCopies + " of " + book.totalCopies + " available"
          : "Out of Stock — 0 of " + book.totalCopies + " available"),
        el("div", { className: "book-card-actions" },
          el("button", {
            type: "button",
            className: "btn btn-amber btn-sm",
            disabled: !book.borrowable,
            onClick: () => queueBookForIssue(book)
          }, book.borrowable ? "Add to Issue Desk" : "Unavailable"),
          el("button", {
            type: "button",
            className: "btn btn-subtle btn-sm",
            onClick: () => openBookDetailModal(book)
          }, "Details")
        )
      );
      grid.appendChild(card);
    }
  }

  function populateCirculationDropdowns() {
    const studentSelects = [
      document.getElementById("issue-student-select"),
      document.getElementById("drawer-student-select")
    ];
    for (const sel of studentSelects) {
      const prev = sel.value;
      clearNode(sel);
      const activeStudents = state.students.filter(s => s.status === "ACTIVE");
      if (activeStudents.length === 0) {
        sel.appendChild(el("option", { value: "" }, "No active students registered"));
      } else {
        for (const s of activeStudents) {
          sel.appendChild(el("option", {
            value: s.id,
            selected: s.id === prev
          }, s.id + " — " + s.fullName + " (" + s.activeLoans + "/" + s.maxBorrowLimit + " borrowed)"));
        }
      }
    }

    const bookSel = document.getElementById("issue-book-select");
    const prevBook = bookSel.value;
    clearNode(bookSel);
    const availableBooks = state.books.filter(b => b.borrowable);
    if (availableBooks.length === 0) {
      bookSel.appendChild(el("option", { value: "" }, "No available books in current filter"));
    } else {
      for (const b of availableBooks) {
        bookSel.appendChild(el("option", {
          value: b.id,
          selected: b.id === prevBook
        }, b.id + " — " + b.title + " (" + b.availableCopies + " avail)"));
      }
    }
  }

  function renderLoansTable() {
    const tbody = document.getElementById("loans-table-body");
    clearNode(tbody);
    const filterTerm = state.loanSearch.trim().toLowerCase();
    const visible = state.loans.filter(l => {
      if (!filterTerm) return true;
      return (l.loanId + " " + l.bookId + " " + (l.bookTitle || "") + " " + l.studentId + " " + (l.studentName || ""))
        .toLowerCase().includes(filterTerm);
    });

    if (visible.length === 0) {
      tbody.appendChild(el("tr", null, el("td", { colSpan: 9, className: "muted-text" }, "No matching loan records.")));
      return;
    }

    for (const l of visible) {
      const statusBadge = l.status === "RETURNED"
        ? el("span", { className: "badge badge-neutral" }, "RETURNED")
        : l.overdue
          ? el("span", { className: "badge badge-bad" }, "OVERDUE (" + l.overdueDays + "d)")
          : el("span", { className: "badge badge-ok" }, "ISSUED");

      const actionsCell = el("td", { className: "table-actions" });
      if (l.status === "ISSUED") {
        actionsCell.appendChild(el("button", {
          type: "button",
          className: "btn btn-orange btn-sm",
          onClick: () => handleReturnLoan(l.loanId)
        }, "Return"));
        if (!l.overdue) {
          actionsCell.appendChild(el("button", {
            type: "button",
            className: "btn btn-subtle btn-sm",
            onClick: () => handleRenewLoan(l.loanId)
          }, "Renew"));
        }
      } else {
        actionsCell.appendChild(el("span", { className: "muted-text" }, "Completed"));
      }

      tbody.appendChild(el("tr", null,
        el("td", { className: "mono" }, l.loanId),
        el("td", null, (l.bookTitle || l.bookId) + " (", el("span", { className: "mono" }, l.bookId), ")"),
        el("td", null, (l.studentName || l.studentId) + " (", el("span", { className: "mono" }, l.studentId), ")"),
        el("td", null, l.issueDate),
        el("td", null, l.dueDate),
        el("td", null, l.returnDate || "-"),
        el("td", null, statusBadge),
        el("td", { className: "mono" }, "$" + l.fine),
        actionsCell
      ));
    }
  }

  function renderStudentsTable() {
    const tbody = document.getElementById("students-table-body");
    clearNode(tbody);
    document.getElementById("student-count-label").textContent = state.students.length + " student(s)";
    if (state.students.length === 0) {
      tbody.appendChild(el("tr", null, el("td", { colSpan: 8, className: "muted-text" }, "No students found.")));
      return;
    }

    const canEdit = state.user && state.user.permissions.manageCatalogAndStudents;
    for (const s of state.students) {
      const badgeClass = s.status === "ACTIVE" ? "badge-ok" : (s.status === "SUSPENDED" ? "badge-bad" : "badge-neutral");
      const actions = el("td", { className: "table-actions" },
        el("button", {
          type: "button",
          className: "btn btn-subtle btn-sm",
          onClick: () => openStudentProfileModal(s.id)
        }, "Profile & Loans")
      );
      if (canEdit) {
        actions.appendChild(el("button", {
          type: "button",
          className: "btn btn-subtle btn-sm",
          onClick: () => openStudentFormModal(s)
        }, "Edit"));
        if (parseFloat(s.outstandingFine) > 0) {
          actions.appendChild(el("button", {
            type: "button",
            className: "btn btn-amber btn-sm",
            onClick: () => openPayFineModal(s)
          }, "Pay Fine"));
        }
      }

      tbody.appendChild(el("tr", null,
        el("td", { className: "mono" }, s.id),
        el("td", null, s.fullName, el("div", { className: "muted-text" }, s.email)),
        el("td", null, s.department),
        el("td", null, String(s.enrollmentYear)),
        el("td", null, el("span", { className: "badge " + badgeClass }, s.status)),
        el("td", { className: "mono" }, s.activeLoans + " / " + s.maxBorrowLimit),
        el("td", { className: "mono" }, "$" + s.outstandingFine),
        actions
      ));
    }
  }

  function renderKpis() {
    const strip = document.getElementById("kpi-strip");
    clearNode(strip);
    if (!state.summary) return;
    const s = state.summary;
    const items = [
      ["Catalog Titles", s.totalTitles + " (" + s.availableTitles + " in stock)"],
      ["Physical Copies", s.availableCopies + " / " + s.totalCopies + " avail"],
      ["Active Students", s.activeStudents + " / " + s.totalStudents],
      ["Active Loans", s.activeLoans + " (" + s.overdueLoans + " overdue)"]
    ];
    for (const [label, val] of items) {
      strip.appendChild(el("div", { className: "kpi-card" },
        el("div", { className: "kpi-label" }, label),
        el("div", { className: "kpi-value" }, val)));
    }
  }

  function renderStaffTable(staff) {
    const tbody = document.getElementById("staff-table-body");
    clearNode(tbody);
    for (const u of staff) {
      tbody.appendChild(el("tr", null,
        el("td", { className: "mono" }, u.username),
        el("td", null, u.fullName),
        el("td", null, u.role),
        el("td", null, el("span", { className: "badge " + (u.active ? "badge-ok" : "badge-bad") },
          u.active ? "ACTIVE" : "DISABLED")),
        el("td", null, el("button", {
          type: "button",
          className: "btn btn-subtle btn-sm",
          onClick: async () => {
            try {
              await apiFetch("/api/staff/" + encodeURIComponent(u.username) + "/status", {
                method: "POST",
                body: { active: !u.active }
              });
              showToast("Updated status for " + u.username, "success");
              await loadAdminPanels();
            } catch (err) {
              showToast(err.message, "error");
            }
          }
        }, u.active ? "Deactivate" : "Activate"))
      ));
    }
  }

  function renderAuditTable(events) {
    const tbody = document.getElementById("audit-table-body");
    clearNode(tbody);
    for (const e of events) {
      const outcomeCls = e.outcome === "SUCCESS" ? "badge-ok" : (e.outcome === "LOCKED" ? "badge-bad" : "badge-warn");
      tbody.appendChild(el("tr", null,
        el("td", { className: "mono" }, e.eventId),
        el("td", { className: "mono" }, e.timestamp),
        el("td", { className: "mono" }, e.actorUsername),
        el("td", null, e.action),
        el("td", { className: "mono" }, e.targetType + ":" + e.targetId),
        el("td", null, el("span", { className: "badge " + outcomeCls }, e.outcome)),
        el("td", null, e.details)
      ));
    }
  }

  // Issue Desk Drawer (Amazon Cart Pattern)
  function queueBookForIssue(book) {
    if (!state.issueQueue.some(item => item.id === book.id)) {
      state.issueQueue.push(book);
      renderIssueDrawer();
      showToast("Added '" + book.title + "' to Issue Desk.", "success");
    }
    openIssueDrawer();
  }

  function renderIssueDrawer() {
    document.getElementById("desk-badge-count").textContent = String(state.issueQueue.length);
    const list = document.getElementById("drawer-items");
    clearNode(list);
    if (state.issueQueue.length === 0) {
      list.appendChild(el("p", { className: "muted-text" },
        "No books queued yet. Click 'Add to Issue Desk' on any available book."));
      return;
    }
    for (const book of state.issueQueue) {
      list.appendChild(el("div", { className: "drawer-item" },
        el("div", null,
          el("strong", null, book.title),
          el("div", { className: "muted-text" }, book.id + " | " + book.availableCopies + " available")),
        el("button", {
          type: "button",
          className: "btn btn-danger btn-sm",
          onClick: () => {
            state.issueQueue = state.issueQueue.filter(b => b.id !== book.id);
            renderIssueDrawer();
          }
        }, "Remove")
      ));
    }
  }

  function openIssueDrawer() {
    renderIssueDrawer();
    document.getElementById("drawer-backdrop").classList.remove("hidden");
    document.getElementById("issue-drawer").classList.remove("hidden");
  }

  function closeIssueDrawer() {
    document.getElementById("drawer-backdrop").classList.add("hidden");
    document.getElementById("issue-drawer").classList.add("hidden");
  }

  // Modals
  function openModal(title, contentNode) {
    document.getElementById("modal-title").textContent = title;
    const body = document.getElementById("modal-body");
    clearNode(body);
    body.appendChild(contentNode);
    document.getElementById("modal-backdrop").classList.remove("hidden");
    document.getElementById("app-modal").classList.remove("hidden");
  }

  function closeModal() {
    document.getElementById("modal-backdrop").classList.add("hidden");
    document.getElementById("app-modal").classList.add("hidden");
  }

  function openBookDetailModal(book) {
    const canManage = state.user && state.user.permissions.manageCatalogAndStudents;
    const content = el("div", null,
      el("p", null, el("strong", null, "Author: "), book.author),
      el("p", null, el("strong", null, "Book ID: "), el("span", { className: "mono" }, book.id),
        " | ", el("strong", null, "ISBN: "), el("span", { className: "mono" }, book.isbn)),
      el("p", null, el("strong", null, "Category: "), book.category, " | ",
        el("strong", null, "Year: "), String(book.publicationYear)),
      el("p", null, el("strong", null, "Inventory: "),
        book.availableCopies + " available / " + book.totalCopies + " total (" + book.issuedCopies + " issued)")
    );

    const footer = el("div", { className: "modal-footer-row" });
    if (book.borrowable) {
      footer.appendChild(el("button", {
        type: "button",
        className: "btn btn-amber",
        onClick: () => { closeModal(); queueBookForIssue(book); }
      }, "Add to Issue Desk"));
    }
    if (canManage) {
      footer.appendChild(el("button", {
        type: "button",
        className: "btn btn-subtle",
        onClick: () => openBookFormModal(book)
      }, "Edit Book"));
      footer.appendChild(el("button", {
        type: "button",
        className: "btn btn-subtle",
        onClick: () => adjustCopiesPrompt(book, 1)
      }, "+1 Copy"));
      footer.appendChild(el("button", {
        type: "button",
        className: "btn btn-subtle",
        disabled: book.totalCopies <= 1 || book.availableCopies <= 0,
        onClick: () => adjustCopiesPrompt(book, -1)
      }, "-1 Copy"));
      footer.appendChild(el("button", {
        type: "button",
        className: "btn btn-danger",
        onClick: () => deleteBook(book)
      }, "Remove Book"));
    }
    content.appendChild(footer);
    openModal(book.title, content);
  }

  function openBookFormModal(existing) {
    const isEdit = Boolean(existing);
    const idIn = el("input", { type: "text", required: true, value: isEdit ? existing.id : "", disabled: isEdit, placeholder: "BK-1010" });
    const isbnIn = el("input", { type: "text", required: true, value: isEdit ? existing.isbn : "", disabled: isEdit, placeholder: "9780134685991" });
    const titleIn = el("input", { type: "text", required: true, value: isEdit ? existing.title : "", placeholder: "Book Title" });
    const authorIn = el("input", { type: "text", required: true, value: isEdit ? existing.author : "", placeholder: "Author Name" });
    const catIn = el("input", { type: "text", required: true, value: isEdit ? existing.category : "", placeholder: "Software Engineering" });
    const yearIn = el("input", { type: "number", required: true, value: isEdit ? existing.publicationYear : 2024 });
    const copiesIn = el("input", { type: "number", required: true, min: 1, value: isEdit ? existing.totalCopies : 3, disabled: isEdit });

    const form = el("form", {
      className: "stack-form",
      onSubmit: async (e) => {
        e.preventDefault();
        try {
          if (isEdit) {
            await apiFetch("/api/books/" + encodeURIComponent(existing.id), {
              method: "PUT",
              body: {
                title: titleIn.value,
                author: authorIn.value,
                category: catIn.value,
                publicationYear: Number(yearIn.value)
              }
            });
            showToast("Updated book " + existing.id, "success");
          } else {
            await apiFetch("/api/books", {
              method: "POST",
              body: {
                bookId: idIn.value,
                isbn: isbnIn.value,
                title: titleIn.value,
                author: authorIn.value,
                category: catIn.value,
                publicationYear: Number(yearIn.value),
                totalCopies: Number(copiesIn.value)
              }
            });
            showToast("Added new book to catalog.", "success");
          }
          closeModal();
          await refreshAllData();
        } catch (err) {
          showToast(err.message, "error");
        }
      }
    },
      el("div", { className: "form-row-2" },
        el("div", { className: "field" }, el("label", null, "Book ID"), idIn),
        el("div", { className: "field" }, el("label", null, "ISBN-10 or ISBN-13"), isbnIn)),
      el("div", { className: "field" }, el("label", null, "Title"), titleIn),
      el("div", { className: "form-row-2" },
        el("div", { className: "field" }, el("label", null, "Author"), authorIn),
        el("div", { className: "field" }, el("label", null, "Category"), catIn)),
      el("div", { className: "form-row-2" },
        el("div", { className: "field" }, el("label", null, "Publication Year"), yearIn),
        el("div", { className: "field" }, el("label", null, "Total Copies"), copiesIn)),
      el("div", { className: "modal-footer-row" },
        el("button", { type: "button", className: "btn btn-subtle", onClick: closeModal }, "Cancel"),
        el("button", { type: "submit", className: "btn btn-amber" }, isEdit ? "Save Changes" : "Add Book"))
    );
    openModal(isEdit ? "Edit Book Details" : "Add New Book", form);
  }

  async function adjustCopiesPrompt(book, delta) {
    try {
      await apiFetch("/api/books/" + encodeURIComponent(book.id) + "/copies", {
        method: "POST",
        body: { delta }
      });
      closeModal();
      showToast("Updated copy count for " + book.id, "success");
      await refreshAllData();
    } catch (err) {
      showToast(err.message, "error");
    }
  }

  async function deleteBook(book) {
    try {
      await apiFetch("/api/books/" + encodeURIComponent(book.id), { method: "DELETE" });
      closeModal();
      showToast("Removed book " + book.id, "success");
      await refreshAllData();
    } catch (err) {
      showToast(err.message, "error");
    }
  }

  function openStudentFormModal(existing) {
    const isEdit = Boolean(existing);
    const idIn = el("input", { type: "text", required: true, value: isEdit ? existing.id : "", disabled: isEdit, placeholder: "STU-1010" });
    const nameIn = el("input", { type: "text", required: true, value: isEdit ? existing.fullName : "", placeholder: "Full Name" });
    const emailIn = el("input", { type: "email", required: true, value: isEdit ? existing.email : "", placeholder: "student@university.edu" });
    const phoneIn = el("input", { type: "tel", required: true, value: isEdit ? existing.phone : "", placeholder: "+919876543210" });
    const deptIn = el("input", { type: "text", required: true, value: isEdit ? existing.department : "", placeholder: "Computer Science" });
    const yearIn = el("input", { type: "number", required: true, value: isEdit ? existing.enrollmentYear : 2025 });
    const limitIn = el("input", { type: "number", required: true, min: 1, max: 20, value: isEdit ? existing.maxBorrowLimit : 5 });

    const form = el("form", {
      className: "stack-form",
      onSubmit: async (e) => {
        e.preventDefault();
        try {
          if (isEdit) {
            await apiFetch("/api/students/" + encodeURIComponent(existing.id), {
              method: "PUT",
              body: {
                fullName: nameIn.value,
                email: emailIn.value,
                phone: phoneIn.value,
                department: deptIn.value,
                enrollmentYear: Number(yearIn.value),
                maxBorrowLimit: Number(limitIn.value)
              }
            });
            showToast("Updated student " + existing.id, "success");
          } else {
            await apiFetch("/api/students", {
              method: "POST",
              body: {
                studentId: idIn.value,
                fullName: nameIn.value,
                email: emailIn.value,
                phone: phoneIn.value,
                department: deptIn.value,
                enrollmentYear: Number(yearIn.value),
                maxBorrowLimit: Number(limitIn.value)
              }
            });
            showToast("Registered new student.", "success");
          }
          closeModal();
          await refreshAllData();
        } catch (err) {
          showToast(err.message, "error");
        }
      }
    },
      el("div", { className: "form-row-2" },
        el("div", { className: "field" }, el("label", null, "Student ID"), idIn),
        el("div", { className: "field" }, el("label", null, "Full Name"), nameIn)),
      el("div", { className: "form-row-2" },
        el("div", { className: "field" }, el("label", null, "Email"), emailIn),
        el("div", { className: "field" }, el("label", null, "Phone"), phoneIn)),
      el("div", { className: "form-row-2" },
        el("div", { className: "field" }, el("label", null, "Department"), deptIn),
        el("div", { className: "field" }, el("label", null, "Enrollment Year"), yearIn)),
      el("div", { className: "field" }, el("label", null, "Max Borrow Limit"), limitIn),
      el("div", { className: "modal-footer-row" },
        el("button", { type: "button", className: "btn btn-subtle", onClick: closeModal }, "Cancel"),
        el("button", { type: "submit", className: "btn btn-amber" }, isEdit ? "Save Changes" : "Register Student"))
    );
    openModal(isEdit ? "Edit Student " + existing.id : "Register New Student", form);
  }

  async function openStudentProfileModal(studentId) {
    try {
      const data = await apiFetch("/api/students/" + encodeURIComponent(studentId));
      const s = data.student;
      const canEdit = state.user && state.user.permissions.manageCatalogAndStudents;

      const statusSel = el("select", null,
        el("option", { value: "ACTIVE", selected: s.status === "ACTIVE" }, "ACTIVE"),
        el("option", { value: "SUSPENDED", selected: s.status === "SUSPENDED" }, "SUSPENDED"),
        el("option", { value: "GRADUATED", selected: s.status === "GRADUATED" }, "GRADUATED"));

      const container = el("div", null,
        el("p", null, el("strong", null, "ID: "), el("span", { className: "mono" }, s.id),
          " | ", el("strong", null, "Department: "), s.department),
        el("p", null, el("strong", null, "Email: "), s.email, " | ", el("strong", null, "Phone: "), s.phone),
        el("p", null, el("strong", null, "Quota: "), s.activeLoans + " / " + s.maxBorrowLimit,
          " | ", el("strong", null, "Unpaid Fine: "), el("span", { className: "mono" }, "$" + s.outstandingFine))
      );

      if (canEdit) {
        container.appendChild(el("div", { className: "panel-header-row" },
          statusSel,
          el("button", {
            type: "button",
            className: "btn btn-subtle btn-sm",
            onClick: async () => {
              try {
                await apiFetch("/api/students/" + encodeURIComponent(s.id) + "/status", {
                  method: "POST",
                  body: { status: statusSel.value }
                });
                closeModal();
                showToast("Updated student status.", "success");
                await refreshAllData();
              } catch (err) { showToast(err.message, "error"); }
            }
          }, "Update Status"),
          el("button", {
            type: "button",
            className: "btn btn-danger btn-sm",
            onClick: async () => {
              try {
                await apiFetch("/api/students/" + encodeURIComponent(s.id), { method: "DELETE" });
                closeModal();
                showToast("Student removed.", "success");
                await refreshAllData();
              } catch (err) { showToast(err.message, "error"); }
            }
          }, "Remove Student")
        ));
      }

      container.appendChild(el("h4", null, "Loan History (" + data.loans.length + ")"));
      if (data.loans.length === 0) {
        container.appendChild(el("p", { className: "muted-text" }, "No borrowing history for this student."));
      } else {
        const tbl = el("table", { className: "data-table" },
          el("thead", null, el("tr", null,
            el("th", null, "Loan ID"), el("th", null, "Book"), el("th", null, "Due"), el("th", null, "Status"), el("th", null, "Fine"))));
        const tb = el("tbody");
        for (const l of data.loans) {
          tb.appendChild(el("tr", null,
            el("td", { className: "mono" }, l.loanId),
            el("td", null, l.bookTitle || l.bookId),
            el("td", null, l.dueDate),
            el("td", null, l.status),
            el("td", { className: "mono" }, "$" + l.fine)));
        }
        tbl.appendChild(tb);
        container.appendChild(el("div", { className: "table-wrap" }, tbl));
      }
      openModal("Student Profile: " + s.fullName, container);
    } catch (err) {
      showToast(err.message, "error");
    }
  }

  function openPayFineModal(student) {
    const amtIn = el("input", { type: "number", step: "0.01", min: "0.01", value: student.outstandingFine, required: true });
    const form = el("form", {
      className: "stack-form",
      onSubmit: async (e) => {
        e.preventDefault();
        try {
          await apiFetch("/api/students/" + encodeURIComponent(student.id) + "/pay-fine", {
            method: "POST",
            body: { amount: amtIn.value }
          });
          closeModal();
          showToast("Payment recorded for " + student.id, "success");
          await refreshAllData();
        } catch (err) {
          showToast(err.message, "error");
        }
      }
    },
      el("p", null, "Outstanding fine for ", el("strong", null, student.fullName), ": $", student.outstandingFine),
      el("div", { className: "field" }, el("label", null, "Payment Amount ($)"), amtIn),
      el("div", { className: "modal-footer-row" },
        el("button", { type: "button", className: "btn btn-subtle", onClick: closeModal }, "Cancel"),
        el("button", { type: "submit", className: "btn btn-amber" }, "Record Payment"))
    );
    openModal("Pay Student Fine", form);
  }

  function openChangePasswordModal() {
    const curIn = el("input", { type: "password", required: true });
    const newIn = el("input", { type: "password", required: true });
    const form = el("form", {
      className: "stack-form",
      onSubmit: async (e) => {
        e.preventDefault();
        try {
          await apiFetch("/api/auth/change-password", {
            method: "POST",
            body: { currentPassword: curIn.value, newPassword: newIn.value }
          });
          closeModal();
          showToast("Password updated.", "success");
        } catch (err) {
          showToast(err.message, "error");
        }
      }
    },
      el("div", { className: "field" }, el("label", null, "Current Password"), curIn),
      el("div", { className: "field" }, el("label", null, "New Strong Password (10+ chars)"), newIn),
      el("div", { className: "modal-footer-row" },
        el("button", { type: "button", className: "btn btn-subtle", onClick: closeModal }, "Cancel"),
        el("button", { type: "submit", className: "btn btn-amber" }, "Update Password"))
    );
    openModal("Change Password", form);
  }

  function openAddStaffModal() {
    const userIn = el("input", { type: "text", required: true, placeholder: "librarian1" });
    const nameIn = el("input", { type: "text", required: true, placeholder: "Full Name" });
    const emailIn = el("input", { type: "email", required: true, placeholder: "staff@library.edu" });
    const phoneIn = el("input", { type: "tel", required: true, placeholder: "+15551234567" });
    const roleSel = el("select", null,
      el("option", { value: "LIBRARIAN" }, "LIBRARIAN"),
      el("option", { value: "ASSISTANT" }, "ASSISTANT"),
      el("option", { value: "ADMIN" }, "ADMIN"));
    const pwIn = el("input", { type: "password", required: true, placeholder: "StrongPass@2026!" });

    const form = el("form", {
      className: "stack-form",
      onSubmit: async (e) => {
        e.preventDefault();
        try {
          await apiFetch("/api/staff", {
            method: "POST",
            body: {
              username: userIn.value,
              fullName: nameIn.value,
              email: emailIn.value,
              phone: phoneIn.value,
              role: roleSel.value,
              password: pwIn.value
            }
          });
          closeModal();
          showToast("Created staff account.", "success");
          await loadAdminPanels();
        } catch (err) {
          showToast(err.message, "error");
        }
      }
    },
      el("div", { className: "form-row-2" },
        el("div", { className: "field" }, el("label", null, "Username"), userIn),
        el("div", { className: "field" }, el("label", null, "Full Name"), nameIn)),
      el("div", { className: "form-row-2" },
        el("div", { className: "field" }, el("label", null, "Email"), emailIn),
        el("div", { className: "field" }, el("label", null, "Phone"), phoneIn)),
      el("div", { className: "form-row-2" },
        el("div", { className: "field" }, el("label", null, "Role"), roleSel),
        el("div", { className: "field" }, el("label", null, "Password"), pwIn)),
      el("div", { className: "modal-footer-row" },
        el("button", { type: "button", className: "btn btn-subtle", onClick: closeModal }, "Cancel"),
        el("button", { type: "submit", className: "btn btn-amber" }, "Create Staff Account"))
    );
    openModal("Create Staff Account", form);
  }

  async function handleReturnLoan(loanId) {
    try {
      const res = await apiFetch("/api/loans/return", { method: "POST", body: { loanId } });
      showToast("Returned " + loanId + " (Fine: $" + res.loan.fine + ")", "success");
      await refreshAllData();
    } catch (err) {
      showToast(err.message, "error");
    }
  }

  async function handleRenewLoan(loanId) {
    try {
      const res = await apiFetch("/api/loans/" + encodeURIComponent(loanId) + "/renew", { method: "POST", body: {} });
      showToast("Renewed " + loanId + " until " + res.loan.dueDate, "success");
      await refreshAllData();
    } catch (err) {
      showToast(err.message, "error");
    }
  }

  function downloadCsv(filename, csvText) {
    const blob = new Blob([csvText], { type: "text/csv;charset=utf-8" });
    const url = URL.createObjectURL(blob);
    const link = document.createElement("a");
    link.href = url;
    link.download = filename;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    URL.revokeObjectURL(url);
  }

  function switchTab(tabName) {
    if (tabName === "available") {
      state.availabilityFilter = "AVAILABLE_ONLY";
      const radio = document.querySelector('input[name="avail-filter"][value="AVAILABLE_ONLY"]');
      if (radio) radio.checked = true;
      state.activeTab = "catalog";
      loadBooks();
    } else if (tabName === "catalog") {
      if (state.availabilityFilter !== "ALL") {
        state.availabilityFilter = "ALL";
        const radio = document.querySelector('input[name="avail-filter"][value="ALL"]');
        if (radio) radio.checked = true;
        loadBooks();
      }
      state.activeTab = "catalog";
    } else {
      state.activeTab = tabName;
    }

    document.querySelectorAll(".subnav-tab").forEach(btn => {
      btn.classList.toggle("active", btn.dataset.tab === tabName);
    });
    document.getElementById("tab-catalog").classList.toggle("hidden", state.activeTab !== "catalog");
    document.getElementById("tab-circulation").classList.toggle("hidden", state.activeTab !== "circulation");
    document.getElementById("tab-students").classList.toggle("hidden", state.activeTab !== "students");
    document.getElementById("tab-admin").classList.toggle("hidden", state.activeTab !== "admin");

    if (state.activeTab === "admin") {
      loadAdminPanels().catch(err => showToast(err.message, "error"));
    }
  }

  function bindEvents() {
    document.getElementById("bootstrap-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      const pw = document.getElementById("boot-password").value;
      const confirm = document.getElementById("boot-confirm").value;
      if (pw !== confirm) {
        showAuthScreen(true, "Passwords do not match.");
        return;
      }
      try {
        const res = await apiFetch("/api/auth/bootstrap", {
          method: "POST",
          body: {
            username: document.getElementById("boot-username").value,
            fullName: document.getElementById("boot-fullname").value,
            email: document.getElementById("boot-email").value,
            phone: document.getElementById("boot-phone").value,
            password: pw,
            seedSampleData: document.getElementById("boot-seed").checked
          }
        });
        document.getElementById("boot-password").value = "";
        document.getElementById("boot-confirm").value = "";
        onAuthenticated(res);
      } catch (err) {
        showAuthScreen(true, err.message);
      }
    });

    document.getElementById("login-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const res = await apiFetch("/api/auth/login", {
          method: "POST",
          body: {
            username: document.getElementById("login-username").value,
            password: document.getElementById("login-password").value
          }
        });
        document.getElementById("login-password").value = "";
        onAuthenticated(res);
      } catch (err) {
        showAuthMode("login", err.message);
      }
    });

    document.getElementById("show-forgot-btn").addEventListener("click", () => {
      const loginUser = document.getElementById("login-username").value.trim();
      if (loginUser) {
        document.getElementById("forgot-username").value = loginUser;
      }
      showAuthMode("forgot");
    });

    document.getElementById("forgot-back-btn").addEventListener("click", () => showAuthMode("login"));

    document.getElementById("request-recovery-code-btn").addEventListener("click", async () => {
      const username = document.getElementById("forgot-username").value.trim();
      if (!username) {
        showAuthMode("forgot", "Enter your staff username first.");
        return;
      }
      try {
        const res = await apiFetch("/api/auth/request-recovery", {
          method: "POST",
          body: { username }
        });
        showAuthMode("forgot", null, res.message);
      } catch (err) {
        showAuthMode("forgot", err.message);
      }
    });

    document.getElementById("forgot-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      const pw = document.getElementById("forgot-password").value;
      const confirm = document.getElementById("forgot-confirm").value;
      if (pw !== confirm) {
        showAuthMode("forgot", "Passwords do not match.");
        return;
      }
      const username = document.getElementById("forgot-username").value.trim();
      try {
        const res = await apiFetch("/api/auth/reset-password", {
          method: "POST",
          body: {
            username,
            recoveryCode: document.getElementById("forgot-code").value,
            newPassword: pw
          }
        });
        document.getElementById("forgot-code").value = "";
        document.getElementById("forgot-password").value = "";
        document.getElementById("forgot-confirm").value = "";
        document.getElementById("login-username").value = username;
        showAuthMode("login", null, res.message);
      } catch (err) {
        showAuthMode("forgot", err.message);
      }
    });

    document.getElementById("show-create-id-btn").addEventListener("click", () => showAuthMode("create"));
    document.getElementById("create-id-back-btn").addEventListener("click", () => showAuthMode("login"));

    document.querySelectorAll("[data-reg-mode]").forEach(btn => {
      btn.addEventListener("click", () => {
        state.regAuthMode = btn.dataset.regMode;
        document.querySelectorAll("[data-reg-mode]").forEach(b => b.classList.toggle("active", b === btn));
        document.getElementById("reg-mode-code-box").classList.toggle("hidden", state.regAuthMode !== "code");
        document.getElementById("reg-mode-admin-box").classList.toggle("hidden", state.regAuthMode !== "admin");
      });
    });

    document.getElementById("request-reg-code-btn").addEventListener("click", async () => {
      try {
        const res = await apiFetch("/api/auth/request-registration-code", {
          method: "POST",
          body: {}
        });
        showAuthMode("create", null, res.message);
      } catch (err) {
        showAuthMode("create", err.message);
      }
    });

    document.getElementById("create-id-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      const pw = document.getElementById("reg-password").value;
      const confirm = document.getElementById("reg-confirm").value;
      if (pw !== confirm) {
        showAuthMode("create", "Passwords do not match.");
        return;
      }
      try {
        const payload = {
          authMode: state.regAuthMode,
          authorizationCode: document.getElementById("reg-auth-code").value,
          adminUsername: document.getElementById("reg-admin-user").value,
          adminPassword: document.getElementById("reg-admin-pass").value,
          username: document.getElementById("reg-username").value,
          fullName: document.getElementById("reg-fullname").value,
          email: document.getElementById("reg-email").value,
          phone: document.getElementById("reg-phone").value,
          role: document.getElementById("reg-role").value,
          password: pw
        };
        const res = await apiFetch("/api/auth/register", { method: "POST", body: payload });
        document.getElementById("reg-auth-code").value = "";
        document.getElementById("reg-admin-pass").value = "";
        document.getElementById("reg-password").value = "";
        document.getElementById("reg-confirm").value = "";
        onAuthenticated(res);
        showToast("Staff ID created and signed in.", "success");
      } catch (err) {
        showAuthMode("create", err.message);
      }
    });

    document.getElementById("logout-btn").addEventListener("click", async () => {
      try { await apiFetch("/api/auth/logout", { method: "POST", body: {} }); } catch (_) {}
      state.user = null;
      state.csrfToken = null;
      state.issueQueue = [];
      showAuthScreen(false);
    });

    document.getElementById("brand-home-btn").addEventListener("click", () => switchTab("catalog"));
    document.getElementById("nav-account-btn").addEventListener("click", () => switchTab("admin"));
    document.getElementById("nav-returns-btn").addEventListener("click", () => switchTab("circulation"));

    document.querySelectorAll(".subnav-tab").forEach(btn => {
      btn.addEventListener("click", () => switchTab(btn.dataset.tab));
    });

    document.getElementById("global-search-form").addEventListener("submit", (e) => {
      e.preventDefault();
      state.searchQuery = document.getElementById("header-search-input").value.trim();
      state.categoryFilter = document.getElementById("header-category-select").value;
      switchTab("catalog");
      loadBooks().catch(err => showToast(err.message, "error"));
    });

    document.getElementById("header-category-select").addEventListener("change", (e) => {
      state.categoryFilter = e.target.value;
      switchTab("catalog");
      loadBooks().catch(err => showToast(err.message, "error"));
    });

    document.querySelectorAll('input[name="avail-filter"]').forEach(r => {
      r.addEventListener("change", (e) => {
        state.availabilityFilter = e.target.value;
        loadBooks().catch(err => showToast(err.message, "error"));
      });
    });

    document.getElementById("catalog-sort-select").addEventListener("change", (e) => {
      state.sortBy = e.target.value;
      renderBooksGrid();
    });

    document.getElementById("clear-filters-btn").addEventListener("click", () => {
      state.availabilityFilter = "ALL";
      state.categoryFilter = "";
      state.searchQuery = "";
      document.getElementById("header-search-input").value = "";
      document.querySelector('input[name="avail-filter"][value="ALL"]').checked = true;
      loadBooks().catch(err => showToast(err.message, "error"));
    });

    document.getElementById("hero-available-btn").addEventListener("click", () => switchTab("available"));
    document.getElementById("hero-add-book-btn").addEventListener("click", () => openBookFormModal(null));
    document.getElementById("toolbar-add-book-btn").addEventListener("click", () => openBookFormModal(null));
    document.getElementById("open-add-student-btn").addEventListener("click", () => openStudentFormModal(null));

    document.getElementById("issue-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const studentId = document.getElementById("issue-student-select").value;
        const bookId = document.getElementById("issue-book-select").value;
        const res = await apiFetch("/api/loans/issue", { method: "POST", body: { studentId, bookId } });
        showToast("Issued " + res.loan.loanId + " (Due " + res.loan.dueDate + ")", "success");
        await refreshAllData();
      } catch (err) {
        showToast(err.message, "error");
      }
    });

    document.getElementById("return-form").addEventListener("submit", async (e) => {
      e.preventDefault();
      try {
        const loanId = document.getElementById("return-loan-id").value.trim();
        const studentId = document.getElementById("return-student-id").value.trim();
        const bookId = document.getElementById("return-book-id").value.trim();
        const res = await apiFetch("/api/loans/return", { method: "POST", body: { loanId, studentId, bookId } });
        document.getElementById("return-loan-id").value = "";
        document.getElementById("return-student-id").value = "";
        document.getElementById("return-book-id").value = "";
        showToast("Returned " + res.loan.loanId + " (Fine: $" + res.loan.fine + ")", "success");
        await refreshAllData();
      } catch (err) {
        showToast(err.message, "error");
      }
    });

    document.querySelectorAll(".pill-btn[data-loan-filter]").forEach(btn => {
      btn.addEventListener("click", () => {
        document.querySelectorAll(".pill-btn[data-loan-filter]").forEach(b => b.classList.remove("active"));
        btn.classList.add("active");
        state.loanFilter = btn.dataset.loanFilter;
        loadLoans().catch(err => showToast(err.message, "error"));
      });
    });

    document.getElementById("loan-search-input").addEventListener("input", (e) => {
      state.loanSearch = e.target.value;
      renderLoansTable();
    });

    let studentTimer = null;
    document.getElementById("student-search-input").addEventListener("input", (e) => {
      state.studentSearch = e.target.value.trim();
      clearTimeout(studentTimer);
      studentTimer = setTimeout(() => loadStudents().catch(err => showToast(err.message, "error")), 180);
    });

    document.getElementById("open-desk-btn").addEventListener("click", openIssueDrawer);
    document.getElementById("close-desk-btn").addEventListener("click", closeIssueDrawer);
    document.getElementById("drawer-backdrop").addEventListener("click", closeIssueDrawer);

    document.getElementById("drawer-issue-all-btn").addEventListener("click", async () => {
      const studentId = document.getElementById("drawer-student-select").value;
      if (!studentId || state.issueQueue.length === 0) {
        showToast("Select a student and at least one book.", "error");
        return;
      }
      const remaining = [];
      let issuedCount = 0;
      for (const book of state.issueQueue) {
        try {
          await apiFetch("/api/loans/issue", { method: "POST", body: { studentId, bookId: book.id } });
          issuedCount++;
        } catch (err) {
          remaining.push(book);
          showToast(book.id + ": " + err.message, "error");
        }
      }
      state.issueQueue = remaining;
      renderIssueDrawer();
      if (issuedCount > 0) {
        showToast("Issued " + issuedCount + " book(s) to " + studentId, "success");
        await refreshAllData();
      }
      if (remaining.length === 0) closeIssueDrawer();
    });

    document.getElementById("export-catalog-btn").addEventListener("click", async () => {
      try {
        const csv = await apiFetch("/api/export/catalog.csv");
        downloadCsv("library_catalog.csv", csv);
        showToast("Catalog CSV downloaded.", "success");
      } catch (err) { showToast(err.message, "error"); }
    });
    document.getElementById("export-loans-btn").addEventListener("click", async () => {
      try {
        const csv = await apiFetch("/api/export/loans.csv");
        downloadCsv("library_loans.csv", csv);
        showToast("Loans CSV downloaded.", "success");
      } catch (err) { showToast(err.message, "error"); }
    });
    document.getElementById("verify-hmac-btn").addEventListener("click", async () => {
      try {
        await apiFetch("/api/admin/verify-integrity", { method: "POST", body: {} });
        showToast("HMAC-SHA256 storage integrity passed.", "success");
        await loadAdminPanels();
      } catch (err) { showToast(err.message, "error"); }
    });
    document.getElementById("seed-demo-btn").addEventListener("click", async () => {
      try {
        const res = await apiFetch("/api/admin/seed", { method: "POST", body: {} });
        showToast("Loaded " + res.added + " sample records.", "success");
        await refreshAllData();
      } catch (err) { showToast(err.message, "error"); }
    });
    document.getElementById("change-password-btn").addEventListener("click", openChangePasswordModal);
    document.getElementById("open-add-staff-btn").addEventListener("click", openAddStaffModal);
    document.getElementById("refresh-audit-btn").addEventListener("click", () => {
      loadAdminPanels().catch(err => showToast(err.message, "error"));
    });

    document.getElementById("modal-close-btn").addEventListener("click", closeModal);
    document.getElementById("modal-backdrop").addEventListener("click", closeModal);
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape") {
        closeModal();
        closeIssueDrawer();
      }
    });
  }

  document.addEventListener("DOMContentLoaded", init);
})();

package com.haven.assistant.chat.markdown

/** LaTeX command names and the symbols they stand for. Data only, used by the math parser. */
internal object MathSymbols {

    // Lowercase Greek letters are drawn in italic, like variables.
    val GREEK_LOWER = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ",
        "epsilon" to "ε", "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η",
        "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ",
        "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "omicron" to "ο",
        "pi" to "π", "varpi" to "ϖ", "rho" to "ρ", "varrho" to "ϱ",
        "sigma" to "σ", "varsigma" to "ς", "tau" to "τ", "upsilon" to "υ",
        "phi" to "φ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω"
    )

    // Symbols that stand alone like a letter or digit (upright).
    val ORDINARY = mapOf(
        // uppercase Greek
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ",
        "Pi" to "Π", "Sigma" to "Σ", "Upsilon" to "Υ", "Phi" to "Φ", "Psi" to "Ψ",
        "Omega" to "Ω",
        // common signs
        "infty" to "∞", "partial" to "∂", "nabla" to "∇", "forall" to "∀",
        "exists" to "∃", "nexists" to "∄", "emptyset" to "∅", "varnothing" to "∅",
        "neg" to "¬", "lnot" to "¬", "angle" to "∠", "degree" to "°", "circ" to "∘",
        "prime" to "′", "hbar" to "ℏ", "ell" to "ℓ", "Re" to "ℜ", "Im" to "ℑ",
        "aleph" to "ℵ", "therefore" to "∴", "because" to "∵", "square" to "□",
        "triangle" to "△", "checkmark" to "✓", "top" to "⊤", "bot" to "⊥",
        "langle" to "⟨", "rangle" to "⟩", "lfloor" to "⌊", "rfloor" to "⌋",
        "lceil" to "⌈", "rceil" to "⌉", "lbrace" to "{", "rbrace" to "}",
        "vert" to "|", "Vert" to "‖", "backslash" to "\\", "dagger" to "†",
        "ddagger" to "‡", "S" to "§", "P" to "¶", "copyright" to "©",
        "dots" to "…"
    )

    // "Three dots" signs: drawn with a little space around them.
    val ELLIPSIS = mapOf(
        "ldots" to "…", "cdots" to "⋯", "vdots" to "⋮", "ddots" to "⋱"
    )

    // Calculation signs between two things (space around, unless used as a sign).
    val BINARY = mapOf(
        "times" to "×", "cdot" to "·", "pm" to "±", "mp" to "∓", "div" to "÷",
        "ast" to "∗", "star" to "⋆", "bullet" to "•", "cup" to "∪", "cap" to "∩",
        "wedge" to "∧", "land" to "∧", "vee" to "∨", "lor" to "∨", "oplus" to "⊕",
        "otimes" to "⊗", "setminus" to "∖", "odot" to "⊙"
    )

    // Signs that compare or connect (more space around them).
    val RELATIONS = mapOf(
        "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥", "ne" to "≠",
        "neq" to "≠", "approx" to "≈", "equiv" to "≡", "sim" to "∼", "simeq" to "≃",
        "cong" to "≅", "lt" to "<", "gt" to ">", "leqslant" to "≤", "geqslant" to "≥",
        "propto" to "∝", "in" to "∈", "notin" to "∉", "ni" to "∋",
        "subset" to "⊂", "supset" to "⊃", "subseteq" to "⊆", "supseteq" to "⊇",
        "ll" to "≪", "gg" to "≫", "perp" to "⊥", "parallel" to "∥", "mid" to "∣",
        "to" to "→", "rightarrow" to "→", "leftarrow" to "←", "gets" to "←",
        "leftrightarrow" to "↔", "Rightarrow" to "⇒", "Leftarrow" to "⇐",
        "Leftrightarrow" to "⇔", "iff" to "⟺", "implies" to "⟹", "impliedby" to "⟸",
        "mapsto" to "↦", "longrightarrow" to "⟶", "longleftarrow" to "⟵",
        "uparrow" to "↑", "downarrow" to "↓", "rightleftharpoons" to "⇌"
    )

    // Big signs that carry limits (written with _ and ^ after them).
    val BIG = mapOf(
        "sum" to "∑", "prod" to "∏", "coprod" to "∐", "int" to "∫", "iint" to "∬",
        "iiint" to "∭", "oint" to "∮", "bigcup" to "⋃", "bigcap" to "⋂",
        "bigoplus" to "⨁", "bigotimes" to "⨂"
    )

    // Function names: written upright, with a little space after.
    val FUNCTIONS = setOf(
        "sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan",
        "sinh", "cosh", "tanh", "coth", "log", "ln", "lg", "exp", "lim", "limsup",
        "liminf", "max", "min", "sup", "inf", "det", "gcd", "deg", "dim", "ker",
        "arg", "mod", "Pr", "hom", "tr", "rank"
    )

    // Commands that only change the look in real LaTeX. We just skip them.
    val IGNORED = setOf(
        "displaystyle", "textstyle", "scriptstyle", "scriptscriptstyle",
        "limits", "nolimits", "nonumber", "notag", "hline", "relax", "middle",
        "big", "Big", "bigg", "Bigg", "bigl", "bigr", "Bigl", "Bigr", "biggl", "biggr",
        "cancel", "boxed", "mathop", "mathrel", "mathbin", "mathord", "underline"
    )

    // Commands followed by a {...} that we throw away.
    val DISCARD_ARG = setOf("label", "tag", "hspace", "vspace", "phantom", "hphantom", "vphantom")

    // Marks put on a single character: \hat{x} -> x + a combining mark.
    val ACCENTS = mapOf(
        "hat" to "\u0302", "widehat" to "\u0302", "bar" to "\u0304",
        "overline" to "\u0305", "vec" to "\u20D7", "overrightarrow" to "\u20D7",
        "tilde" to "\u0303", "widetilde" to "\u0303", "dot" to "\u0307",
        "ddot" to "\u0308"
    )

    // \mathbb{R} and friends.
    val DOUBLE_STRUCK = mapOf(
        'R' to "ℝ", 'N' to "ℕ", 'Z' to "ℤ", 'Q' to "ℚ", 'C' to "ℂ", 'P' to "ℙ", 'H' to "ℍ"
    )

    // \begin{pmatrix} ... \end{pmatrix}: the brackets we draw (rows and columns stay simple).
    val ENV_OPEN = mapOf(
        "pmatrix" to "(", "bmatrix" to "[", "Bmatrix" to "{", "vmatrix" to "|",
        "Vmatrix" to "‖", "cases" to "{"
    )
    val ENV_CLOSE = mapOf(
        "pmatrix" to ")", "bmatrix" to "]", "Bmatrix" to "}", "vmatrix" to "|",
        "Vmatrix" to "‖", "cases" to ""
    )

    // Environments that are followed by a COLUMN CODE like {cc} or {|l|r|}.
    // The code describes the columns, it is not content, so beginEnvironment skips it.
    val ENV_WITH_ARGUMENT = setOf("array", "tabular", "tabular*", "longtable")

    // Spaces (Unicode space characters of different widths).
    const val THIN_SPACE = "\u2009"       // around + - × ...
    const val RELATION_SPACE = "\u2005"   // around = < > ≤ → ...

    // If a fraction part contains one of these (or a space), it gets brackets.
    const val COMPLEX_CHARS = "+−±∓=<>≤≥≠≈·×÷/⋯,∑∏∫"
}

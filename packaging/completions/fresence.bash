_fresence() {
    local word
    COMPREPLY=()
    while IFS=$'\t' read -r word _; do
        [[ $word == "$2"* ]] && COMPREPLY+=("$(printf %q "$word")")
    done < <(fresence __complete "${COMP_WORDS[@]:1:COMP_CWORD}" 2>/dev/null)
}
complete -F _fresence fresence

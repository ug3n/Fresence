function __fresence_complete
    set -l words (commandline -opc)
    fresence __complete $words[2..] "$(commandline -ct)" 2>/dev/null
end
complete -c fresence -f -a '(__fresence_complete)'

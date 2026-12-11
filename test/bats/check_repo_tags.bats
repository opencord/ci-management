#!/usr/bin/env bats
# -----------------------------------------------------------------------
# Copyright 2024 Open Networking Foundation Contributors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
# http:#www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
# -----------------------------------------------------------------------
# SPDX-FileCopyrightText: 2024 Open Networking Foundation Contributors
# SPDX-License-Identifier: Apache-2.0
# -----------------------------------------------------------------------#
# Source: /sandbox/ci-management/jjb/pipeline/voltha/software-upgrades.groovy
# -----------------------------------------------------------------------

bats_require_minimum_version 1.5.0

## -----------------------------------------------------------------------
# This runs before each of the following tests are executed.
## -----------------------------------------------------------------------
setup() {
    source './utils/check_repo_tags.sh'

    ## Slurp a list of repositories to query
    declare -g -a components
    readarray -t components < 'conf/repos/voltha'
}

## -----------------------------------------------------------------------
## Intent: Verify a deploy tag can be resolved from github for each component
## -----------------------------------------------------------------------
@test 'Validate comp_deploy_tag()' {

    local component
    local missing=0
    for component in "${components[@]}";
    do
        declare -a github=()
        gather_comp_deploy github "https://github.com/opencord/${component}"

        printf "\nCOMPONENT: %s\n" "$component" 1>&2
        declare -p github 1>&2

        if [[ -z "${github[0]:-}" ]]; then
            echo "Missing deploy tag: $component" >&2
            missing=1
        fi
    done
    return "$missing"
}

## -----------------------------------------------------------------------
## Intent: Verify a test tag can be resolved from github for each component
## -----------------------------------------------------------------------
@test 'Validate comp_test_tag()' {

    local component
    local missing=0
    for component in "${components[@]}";
    do
        declare -a github=()
        gather_comp_test github "https://github.com/opencord/${component}"

        printf "\nCOMPONENT: %s\n" "$component" 1>&2
        declare -p github 1>&2

        if [[ -z "${github[0]:-}" ]]; then
            echo "Missing test tag: $component" >&2
            missing=1
        fi
    done
    return "$missing"
}

# [EOF]

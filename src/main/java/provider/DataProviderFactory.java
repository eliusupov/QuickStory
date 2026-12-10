/*
	This file is part of the OdinMS Maple Story Server
    Copyright (C) 2008 Patrick Huy <patrick.huy@frz.cc>
		       Matthias Butz <matze@odinms.de>
		       Jan Christian Meyer <vimes@odinms.de>

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as
    published by the Free Software Foundation version 3 as published by
    the Free Software Foundation. You may not use, modify or distribute
    this program under any other version of the GNU Affero General Public
    License.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/
package provider;

import provider.wz.WZFiles;
import provider.wz.XMLWZFile;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class DataProviderFactory {
    private static final Map<WZFiles, DataProvider> PROVIDERS = new ConcurrentHashMap<>(); // the directory walk of a wz tree is the cost, the files are read on each getData

    public static DataProvider getDataProvider(WZFiles in) {
        return PROVIDERS.computeIfAbsent(in, f -> new XMLWZFile(f.getFile()));
    }
}